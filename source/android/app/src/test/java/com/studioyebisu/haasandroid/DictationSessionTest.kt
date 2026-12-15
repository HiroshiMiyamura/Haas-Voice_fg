package com.studioyebisu.haasandroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class DictationSessionTest {
    @Test
    fun dcBiasAndIsolatedImpulsesDoNotTriggerInference() {
        val output = mutableListOf<ShortArray>()
        val segments = DictationSegments { output.add(it) }
        val dc = ShortArray(320) { 900 }
        val click = dc.copyOf().apply { this[40] = 30_000 }
        repeat(50) { index ->
            segments.append(if (index % 5 == 0) click else dc, 320)
        }
        segments.finish()
        assertTrue(output.isEmpty())
    }

    @Test
    fun softSpeechSurvivesWhileSteadyLowNoiseDoesNot() {
        val output = mutableListOf<ShortArray>()
        val segments = DictationSegments { output.add(it) }
        fun send(amplitude: Int, frames: Int) {
            val samples = ShortArray(320) { if (it % 80 < 40) amplitude.toShort() else (-amplitude).toShort() }
            repeat(frames) { segments.append(samples, samples.size) }
        }
        send(29, 150)
        segments.finish()
        assertTrue(output.isEmpty())
        send(1, 50)
        send(22, 10)
        send(2, 50)
        segments.finish()
        assertEquals(1, output.size)
        assertTrue(output.single().count { it.toInt() == 22 } == 1_600)
    }

    @Test
    fun quietPhraseKeepsItsTailAcrossTheSixSecondPauseBoundary() {
        val output = mutableListOf<ShortArray>()
        val segments = DictationSegments { output.add(it) }
        fun send(amplitude: Int, frames: Int) {
            val samples = ShortArray(320) { if (it % 80 < 40) amplitude.toShort() else (-amplitude).toShort() }
            repeat(frames) { segments.append(samples, samples.size) }
        }
        send(1, 50)
        send(35, 250)
        send(1, 75)
        assertTrue(output.isEmpty())
        segments.finish()
        assertEquals(120_000, output.single().size)
    }

    @Test
    fun keepsPreRollAndAQuietShortUtterance() {
        val output = mutableListOf<ShortArray>()
        val segments = DictationSegments { output.add(it) }
        val lead = ShortArray(320) { if (it % 80 < 40) 60 else -60 }
        val vowel = ShortArray(320) { if (it % 80 < 40) 180 else -180 }
        repeat(38) { segments.append(lead, 320) }
        repeat(5) { segments.append(vowel, 320) }
        repeat(20) { segments.append(lead, 320) }
        segments.finish()
        assertEquals(4_800 + 1_600 + 4_800, output.single().size)
        assertEquals(60.toShort(), output.single().first())
        assertEquals(180.toShort(), output.single()[4_800])
    }

    @Test
    fun finishDrainsOnlyAlreadyAvailableFramesAndCancelNeverDrains() {
        for (cancel in listOf(false, true)) {
            val harness = Harness()
            var buffered = 0
            var sourceReads = 0
            harness.open = {
                object : DictationAudioInput {
                    private fun frame(buffer: ShortArray, amplitude: Int): Int {
                        for (index in buffer.indices) {
                            buffer[index] = (if (index % 80 < 40) amplitude else -amplitude).toShort()
                        }
                        return buffer.size
                    }
                    override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
                        if (++sourceReads == 5) {
                            if (cancel) harness.session.cancel() else harness.session.finish()
                        }
                        return frame(buffer, 2_000)
                    }
                    override fun readBuffered(buffer: ShortArray, offset: Int, count: Int): Int {
                        if (++buffered > 2) return 0
                        return frame(buffer, 1_000)
                    }
                    override fun close() = Unit
                }
            }
            assertTrue(harness.session.start())
            harness.capture.runNext()
            harness.drain()
            assertEquals(5, sourceReads)
            if (cancel) {
                assertEquals(0, buffered)
                assertTrue(harness.engine.chunks.isEmpty())
                assertTrue(harness.events.isEmpty())
            } else {
                assertEquals(3, buffered)
                val samples = harness.engine.chunks.single()
                assertEquals(7 * 320, samples.size)
                assertEquals((-1_000).toShort(), samples.last())
            }
        }
    }

    @Test
    fun shortDictationKeepsQuietEdgesAndFinalizesOnce() {
        val harness = Harness()
        harness.open = {
            Input(listOf(1_600 to 30, 6_400 to 2_000, 1_600 to 40)) {
                harness.session.finish()
                harness.session.finish()
            }
        }

        assertTrue(harness.session.start())
        assertTrue(harness.events.isEmpty())
        harness.capture.runNext()
        assertEquals(listOf("processing"), harness.events)
        harness.drain()

        val samples = harness.engine.chunks.single()
        assertEquals(9_600, samples.size)
        assertEquals(30.toShort(), samples.first())
        assertEquals(40.toShort(), samples.last())
        assertEquals(listOf("processing", "result:前半"), harness.events)
    }

    @Test
    fun pauseStartsInferenceBeforeFinishAndOnlyFinalTextIsDelivered() {
        val harness = Harness()
        harness.open = {
            Input(
                listOf(102_400 to 2_000, 9_600 to 0, 12_800 to -2_000),
                onProgress = { samples ->
                    if (samples == 112_000) {
                        harness.main.flush()
                        harness.engine.flush()
                        assertEquals(1, harness.engine.chunks.size)
                        assertTrue(harness.events.isEmpty())
                        assertTrue(harness.levels.isNotEmpty())
                    }
                    if (samples == 124_800) harness.session.finish()
                },
            )
        }

        assertTrue(harness.session.start())
        harness.capture.runNext()
        harness.drain()

        assertEquals(listOf(107_200, 17_600), harness.engine.chunks.map { it.size })
        assertEquals(listOf("processing", "result:前半後半"), harness.events)
    }

    @Test
    fun samplesAndTimerBothCapRecordingAtTwoMinutes() {
        val capped = Harness()
        val input = Input(listOf(121 * 16_000 to 2_000))
        capped.open = { input }
        assertTrue(capped.session.start())
        capped.capture.runNext()
        capped.drain()
        assertEquals(120 * 16_000, input.total)
        assertEquals(120 * 16_000, capped.engine.chunks.sumOf { it.size })
        assertTrue(capped.engine.chunks.all { it.size <= 24 * 16_000 })
        assertEquals(1, capped.events.count { it == "processing" })
        assertEquals(1, capped.events.count { it.startsWith("result:") })

        val timed = Harness()
        val slowInput = Input(
            listOf(8_000 to 2_000),
            onProgress = { samples ->
                if (samples == 8_000) {
                    timed.main.advance(119_999)
                    assertTrue(timed.events.isEmpty())
                    timed.main.advance(1)
                }
            },
        )
        timed.open = { slowInput }
        assertTrue(timed.session.start())
        timed.capture.runNext()
        timed.drain()
        assertEquals(listOf("processing", "result:前半"), timed.events)
        assertTrue(slowInput.closed)
    }

    @Test
    fun microphoneThatDeliversNothingStillEndsOnFinishCapOrCancel() {
        for (ending in listOf("finish", "cap", "cancel")) {
            val harness = Harness()
            var reads = 0
            var closed = false
            harness.open = {
                object : DictationAudioInput {
                    override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
                        if (++reads == 3) {
                            when (ending) {
                                "finish" -> harness.session.finish()
                                "cancel" -> harness.session.cancel()
                                else -> {
                                    harness.main.advance(119_999)
                                    assertTrue(harness.events.isEmpty())
                                    harness.main.advance(1)
                                }
                            }
                        }
                        return 0
                    }
                    override fun close() {
                        closed = true
                    }
                }
            }

            assertTrue(harness.session.start())
            harness.capture.runNext()
            harness.drain()

            assertEquals(3, reads)
            assertTrue(closed)
            assertFalse(DictationSession.busy)
            val expected = if (ending == "cancel") emptyList() else listOf("processing", "error")
            assertEquals(ending, expected, harness.events)
        }
    }

    @Test
    fun lockedDeviceDoesNotOpenTheMicrophone() {
        val harness = Harness()
        harness.unlocked = false
        assertFalse(harness.session.start())
        assertEquals(listOf("error"), harness.events)
        assertFalse(DictationSession.busy)
        assertTrue(harness.main.empty)
    }

    @Test
    fun lockWithoutScreenOffOrMeterClosesMicAndDiscardsSession() {
        val harness = Harness()
        var closed = false
        var reads = 0
        harness.open = {
            object : DictationAudioInput {
                override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
                    check(++reads <= 2)
                    harness.unlocked = reads == 1
                    harness.main.advance(150)
                    return 0
                }

                override fun close() {
                    closed = true
                }
            }
        }
        assertTrue(harness.session.start())
        harness.capture.runNext()
        harness.unlocked = true
        harness.drain()
        assertTrue(closed)
        assertEquals(2, reads)
        assertEquals(0, harness.readyCount)
        assertTrue(harness.engine.chunks.isEmpty())
        assertEquals(listOf("error"), harness.events)
        assertFalse(DictationSession.busy)
        assertTrue(harness.main.empty)
    }

    @Test
    fun lockDuringInferenceOrImmediatelyBeforeDeliveryDropsText() {
        for (pending in listOf(true, false)) {
            val harness = Harness()
            harness.open = { Input(listOf(3_200 to 2_000)) { harness.session.finish() } }
            assertTrue(harness.session.start())
            harness.capture.runNext()
            if (!pending) harness.engine.flush()
            harness.unlocked = false
            if (pending) {
                harness.main.advance(150)
                harness.unlocked = true
            }
            harness.drain()
            assertEquals(listOf("processing", "error"), harness.events)
            assertEquals(if (pending) 0 else 1, harness.engine.chunks.size)
            assertTrue(harness.main.empty)
            assertFalse(DictationSession.busy)
        }
    }

    @Test
    fun silenceAndMicrophoneFailuresProduceOnlyOneError() {
        val silent = Harness()
        silent.open = { Input(listOf(16_000 to 0)) { silent.session.finish() } }
        assertTrue(silent.session.start())
        silent.capture.runNext()
        silent.drain()
        assertEquals(listOf("processing", "error"), silent.events)
        assertTrue(silent.engine.chunks.isEmpty())

        val unavailable = Harness()
        unavailable.open = { throw SecurityException() }
        assertTrue(unavailable.session.start())
        assertTrue(unavailable.events.isEmpty())
        unavailable.capture.runNext()
        unavailable.drain()
        assertEquals(listOf("error"), unavailable.events)

        val broken = Harness()
        val input = Input(listOf(3_200 to 800))
        broken.open = { input }
        assertTrue(broken.session.start())
        broken.capture.runNext()
        broken.drain()
        assertTrue(input.closed)
        assertEquals(listOf("error"), broken.events)
    }

    @Test
    fun readyWaitsForAudioAndIsOnlySentOncePerRecording() {
        val harness = Harness()
        repeat(2) { prior ->
            harness.open = {
                assertEquals(prior, harness.readyCount)
                Input(listOf(6_400 to 900), onProgress = { samples ->
                    harness.main.flush()
                    assertEquals(if (samples == 320) prior else prior + 1, harness.readyCount)
                }) { harness.session.finish() }
            }
            assertTrue(harness.session.start())
            harness.capture.runNext()
            harness.drain()
            assertEquals(prior + 1, harness.readyCount)
        }
    }

    @Test
    fun cancelSuppressesQueuedCallbacksAndAllowsReuseAfterMicRelease() {
        val first = Harness()
        val second = Harness()
        val input = Input(
            listOf(102_400 to 2_000, 9_600 to 0),
            onProgress = { samples ->
                if (samples == 112_000) {
                    first.session.cancel()
                    assertFalse(second.session.start())
                    assertEquals(listOf("error"), second.events)
                }
            },
        )
        first.open = { input }
        assertTrue(first.session.start())
        first.capture.runNext()
        first.drain()
        assertTrue(input.closed)
        assertTrue(first.events.isEmpty())
        assertEquals(0, first.readyCount)
        assertTrue(first.levels.isEmpty())
        assertTrue(first.engine.chunks.isEmpty())

        first.open = { Input(listOf(3_200 to 2_000)) { first.session.finish() } }
        assertTrue(first.session.start())
        first.capture.runNext()
        first.drain()
        assertEquals(listOf("processing", "result:前半"), first.events)
    }

    @Test
    fun cancelSuppressesAnInferenceResultAlreadyPostedToMain() {
        val harness = Harness()
        harness.open = { Input(listOf(3_200 to 2_000)) { harness.session.finish() } }
        assertTrue(harness.session.start())
        harness.capture.runNext()
        harness.engine.flush()
        harness.session.cancel()
        harness.drain()
        assertEquals(listOf("processing"), harness.events)
    }

    @Test
    fun inferenceFailureDiscardsEarlierText() {
        val harness = Harness()
        harness.engine.failOnChunk = 2
        harness.open = {
            Input(listOf(102_400 to 2_000, 9_600 to 0, 6_400 to 2_000)) {
                harness.session.finish()
            }
        }

        assertTrue(harness.session.start())
        harness.capture.runNext()
        harness.drain()

        assertEquals(2, harness.engine.chunks.size)
        assertEquals(listOf("processing", "error"), harness.events)
    }

    private class Harness {
        val main = MainQueue()
        val capture = TaskQueue()
        val engine = FakeInference()
        val events = mutableListOf<String>()
        val levels = mutableListOf<Pair<Float, Float>>()
        lateinit var open: () -> DictationAudioInput
        var readyCount = 0
        var unlocked = true
        val session = DictationSession(
            main, capture, { open() }, engine,
            { level, seconds ->
                assertTrue(level in 0f..1f)
                assertTrue(seconds in 0f..120f)
                levels.add(level to seconds)
            },
            { events.add("processing") },
            { events.add("result:$it") },
            { events.add("error") },
            { readyCount++ },
            deviceUnlocked = { unlocked },
        )

        fun drain() {
            main.flush()
            engine.flush()
            main.flush()
        }
    }

    private class TaskQueue : Executor {
        private val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun runNext() = tasks.removeFirst().run()

        fun flush() {
            while (tasks.isNotEmpty()) runNext()
        }
    }

    private class MainQueue : DictationMain {
        private val tasks = linkedMapOf<Runnable, Long>()
        private var now = 0L
        val empty get() = tasks.isEmpty()

        override fun post(task: Runnable, delayMs: Long) {
            tasks[task] = now + delayMs
        }

        override fun remove(task: Runnable) {
            tasks.remove(task)
        }

        fun advance(millis: Long) {
            now += millis
            flush()
        }

        fun flush() {
            while (true) {
                val task = tasks.entries.firstOrNull { it.value <= now }?.key ?: return
                tasks.remove(task)
                task.run()
            }
        }
    }

    private class FakeInference : DictationInference {
        private val tasks = TaskQueue()
        private var loaded = false
        val chunks = mutableListOf<ShortArray>()
        var failOnChunk = -1

        override fun submit(task: () -> Unit) = tasks.execute(Runnable(task))

        override fun ensureLoaded(): Boolean {
            loaded = true
            return true
        }

        override fun transcribe(samples: ShortArray): String? {
            assertTrue(loaded)
            chunks.add(samples)
            return when (chunks.size) {
                failOnChunk -> null
                1 -> "前半"
                else -> "後半"
            }
        }

        fun flush() = tasks.flush()
    }

    private class Input(
        private val ranges: List<Pair<Int, Int>>,
        private val onProgress: (Int) -> Unit = {},
        private val onEnd: (() -> Unit)? = null,
    ) : DictationAudioInput {
        private var range = 0
        private var offsetInRange = 0
        var total = 0
            private set
        var closed = false
            private set

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            if (range == ranges.size) return -1
            val (length, level) = ranges[range]
            val read = minOf(length - offsetInRange, count)
            for (index in 0 until read) {
                val sign = if ((index + offsetInRange) / 40 % 2 == 0 || level in -100..100) 1 else -1
                buffer[offset + index] = (level * sign).toShort()
            }
            offsetInRange += read
            if (offsetInRange == length) {
                range++
                offsetInRange = 0
            }
            total += read
            onProgress(total)
            if (range == ranges.size) onEnd?.invoke()
            return read
        }

        override fun close() {
            closed = true
        }
    }
}
