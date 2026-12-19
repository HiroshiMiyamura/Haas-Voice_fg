package com.studioyebisu.haasandroid

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "HaasDiag"

internal fun Context.isDictationUnlocked(): Boolean =
    getSystemService(PowerManager::class.java)?.isInteractive == true &&
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false

internal fun Context.isInteractive(): Boolean =
    getSystemService(PowerManager::class.java)?.isInteractive == true

internal fun Context.keyguardLocked(): Boolean =
    getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false

internal interface DictationMain {
    fun post(task: Runnable, delayMs: Long = 0)
    fun remove(task: Runnable)
}

internal interface DictationInference {
    fun submit(task: () -> Unit)
    fun ensureLoaded(): Boolean
    fun transcribe(samples: ShortArray): String?
}

internal class DictationSession(
    private val main: DictationMain,
    private val captureExecutor: Executor,
    private val openAudio: () -> DictationAudioInput,
    private val inference: DictationInference,
    private val onLevel: (Float, Float) -> Unit,
    private val onProcessing: () -> Unit,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {},
    private val deviceUnlocked: () -> Boolean = { true },
) {
    constructor(
        context: Context,
        onLevel: (Float, Float) -> Unit,
        onProcessing: () -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onReady: () -> Unit = {},
        deviceUnlocked: () -> Boolean = { true },
    ) : this(
        HandlerMain(), captureThread, microphone(context.applicationContext), EngineInference(context.applicationContext),
        onLevel, onProcessing, onResult, onError, onReady, deviceUnlocked,
    )

    private data class Meter(val level: Float, val seconds: Float)

    private inner class Run {
        val timeout = Runnable { beginProcessing(this) }
        val checkLock = Runnable { watchLock(this) }
        val stop = AtomicBoolean()
        val aborted = AtomicBoolean()
        val audio = ConcurrentLinkedQueue<ShortArray>()
        val text = StringBuilder()
        val meterPending = AtomicBoolean()
        @Volatile
        var openFailed: String? = null
        @Volatile
        var started = false
        var processing = false
        var ready = false

        @Volatile
        var meter = Meter(0f, 0f)

        @Volatile
        var inferenceError: String? = null

        fun discardAudio() {
            while (true) {
                val samples = audio.poll() ?: return
                inferenceBudget.release(samples.size)
            }
        }

        fun abort(who: String = "unknown") {
            Log.d("HaasDiag", "abort called by=$who stop=${stop.get()} aborted=${aborted.get()} processing=$processing stack=${Thread.currentThread().stackTrace.take(5).joinToString("\n  ")}")
            aborted.set(true)
            stop.set(true)
            discardAudio()
        }
    }

    private var active: Run? = null
    val isActive: Boolean
        get() = active != null

    private inner class Run {
        val timeout = Runnable { beginProcessing(this) }
        val checkLock = Runnable { watchLock(this) }
        val stop = AtomicBoolean()
        val aborted = AtomicBoolean()
        val audio = ConcurrentLinkedQueue<ShortArray>()
        val text = StringBuilder()
        val meterPending = AtomicBoolean()
        @Volatile
        var openFailed: String? = null
        @Volatile
        var started = false
        var processing = false
        var ready = false

        @Volatile
        var meter = Meter(0f, 0f)

        @Volatile
        var inferenceError: String? = null

        fun discardAudio() {
            while (true) {
                val samples = audio.poll() ?: return
                inferenceBudget.release(samples.size)
            }
        }

        fun abort(who: String = "unknown") {
            Log.d("HaasDiag", "abort called by=$who stop=${stop.get()} aborted=${aborted.get()} processing=$processing stack=${Thread.currentThread().stackTrace.take(5).joinToString("\n  ")}")
            aborted.set(true)
            stop.set(true)
            discardAudio()
        }
    }

    fun start(): Boolean {
        if (!deviceUnlocked()) {
            Log.d("HaasDiag", "start: false=deviceUnlocked")
            onError(LOCKED_MESSAGE)
            return false
        }
        if (active != null) {
            Log.d("HaasDiag", "start: true=alreadyActive")
            return true
        }
        if (!micInUse.compareAndSet(false, true)) {
            Log.d("HaasDiag", "start: false=micInUseBusy active=${active != null}")
            onError("録音を開始できません。")
            return false
        }
        Log.d("HaasDiag", "start: minBuffer=${runCatching { AudioRecord.getMinBufferSize(AudioCapture.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) }.getOrNull() ?: -1}")
        val run = Run()
        active = run
        runs.incrementAndGet()
        main.post(run.timeout, MAX_RECORDING_MS)
        main.post(run.checkLock, LOCK_CHECK_MS)
        var openFailed: String? = null
        try {
            captureExecutor.execute { capture(run) }
            val deadline = SystemClock.uptimeMillis() + 5_000L
            while (run.started.not() && run.openFailed == null && run.stop.get().not()) {
                if (SystemClock.uptimeMillis() >= deadline) {
                    Log.d("HaasDiag", "start: false=openTimeout")
                    run.abort("openTimeout")
                    return false
                }
                Thread.sleep(1)
            }
            openFailed = run.openFailed
            if (openFailed == null && run.started) {
                Log.d("HaasDiag", "start: opened")
            }
        } catch (_: RejectedExecutionException) {
            micInUse.set(false)
            Log.d("HaasDiag", "start: false=captureRejected")
            run.abort("captureRejected")
            return false
        }
        if (openFailed != null) {
            run.abort("captureRejected")
            Log.d("HaasDiag", "start: false=openFailed=$openFailed")
            return false
        }
        Log.d("HaasDiag", "start: true")
        return true
    }

    fun rollback(): Boolean {
        val run = active ?: return false
        active = null
        runs.decrementAndGet()
        main.remove(run.timeout)
        main.remove(run.checkLock)
        run.abort("rollback")
        return true
    }

    fun finish() {
        active?.let(::beginProcessing)
    }

    fun cancel() {
        val run = active ?: return
        active = null
        runs.decrementAndGet()
        main.remove(run.timeout)
        main.remove(run.checkLock)
        run.abort("rollback")
    }

    private fun watchLock(run: Run) {
        if (canContinue(run)) main.post(run.checkLock, LOCK_CHECK_MS)
    }

    private fun canContinue(run: Run): Boolean {
        if (active !== run) return false
        if (deviceUnlocked()) return true
        cancel()
        onError(LOCKED_MESSAGE)
        return false
    }

    private fun beginProcessing(run: Run) {
        if (run.processing || !canContinue(run)) return
        run.processing = true
        run.stop.set(true)
        main.remove(run.timeout)
        Log.d("HaasDiag", "beginProcessing: started audioStop")
        onProcessing()
    }

    private fun capture(run: Run) {
        var submittedSpeech = false
        val segments = DictationSegments { samples ->
            submittedSpeech = true
            Log.d("HaasDiag", "capture: submittedSpeech=$submittedSpeech samples=${samples.size}")
            enqueueAudio(run, samples)
        }
        var captureError: String? = null
        try {
            Log.d("HaasDiag", "capture: openAudio starting")
            if (!run.stop.get()) {
                openAudio().use { input ->
                    run.started = true
                    Log.d("HaasDiag", "capture: audio opened")
                    if (!run.stop.get()) {
                        submitInference(run) {
                            if (!inference.ensureLoaded()) run.inferenceError = "音声モデルを読み込めません。"
                            else Log.d("HaasDiag", "capture: inference loaded")
                        }
                        Log.d("HaasDiag", "capture: readAudio starting")
                        readAudio(run, input, segments)
                        Log.d("HaasDiag", "capture: readAudio done")
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            captureError = "録音が中断されました。"
        } catch (_: RuntimeException) {
            captureError = if (run.started) "録音が中断されました。" else "マイクを開始できません。"
            Log.d("HaasDiag", "capture: RuntimeException error=$captureError")
            run.openFailed = captureError
        } finally {
            micInUse.set(false)
        }
        if (run.aborted.get()) {
            Log.d("HaasDiag", "capture: aborted")
            return
        }
        if (captureError != null) {
            run.abort("captureRejected")
            Log.d("HaasDiag", "capture: complete error=$captureError")
            main.post(Runnable { complete(run, error = captureError) })
            return
        }
        main.post(Runnable { beginProcessing(run) })
        segments.finish()
        Log.d("HaasDiag", "capture: postBeginProcessing submittedSpeech=$submittedSpeech")
        if (!submittedSpeech) {
            Log.d("HaasDiag", "capture: complete noSpeech")
            main.post(Runnable { complete(run, error = "音声が聞き取れませんでした。") })
            return
        }
        Log.d("HaasDiag", "capture: submitting final inference")
        val finalQueued = submitInference(run) {
            val text = run.text.toString()
            val error = run.inferenceError ?: "音声が聞き取れませんでした。".takeIf { text.isEmpty() }
            Log.d("HaasDiag", "capture: finalInference text=\"$text\" error=$error")
            main.post(Runnable { complete(run, text, error) })
        }
        if (!finalQueued) {
            Log.d("HaasDiag", "capture: finalInference rejected")
            run.discardAudio()
            main.post(Runnable { complete(run, error = "音声認識に失敗しました。") })
        }
    }

    private fun readAudio(run: Run, input: DictationAudioInput, segments: DictationSegments) {
        val frame = ShortArray(FRAME_SAMPLES)
        var filled = 0
        var total = 0
        var nextMeter = FRAME_SAMPLES
        var zeroCount = 0
        var drainBudget = AudioCapture.SAMPLE_RATE / 2
        while (!run.aborted.get() && total < MAX_SAMPLES && drainBudget > 0) {
            val draining = run.stop.get()
            val requested = minOf(frame.size - filled, MAX_SAMPLES - total, drainBudget)
            val count = if (draining) input.readBuffered(frame, filled, requested)
                else input.read(frame, filled, requested)
            check(count in 0..requested)
            if (count == 0) {
                if (draining) break
                zeroCount += 1
                if (zeroCount > 100) {
                    Log.d("HaasDiag", "readAudio: exit zeroSamples count=$total")
                    break
                }
                Thread.sleep(8)
                continue
            }
            zeroCount = 0
            if (draining) drainBudget -= count
            filled += count
            total += count
            if (filled == frame.size) {
                val level = segments.append(frame, filled)
                filled = 0
                if (total >= nextMeter && !draining) {
                    publishMeter(run, level, total)
                    nextMeter = total + METER_SAMPLES
                }
            }
        }
        Log.d("HaasDiag", "readAudio: exit total=$total")
        if (!run.aborted.get() && filled > 0) segments.append(frame, filled)
    }

    private fun enqueueAudio(run: Run, samples: ShortArray) {
        if (run.aborted.get() || run.inferenceError != null) return
        if (!inferenceBudget.tryAcquire(samples.size)) {
            run.inferenceError = "音声認識が混み合っています。"
            return
        }
        run.audio.add(samples)
        if (run.aborted.get()) {
            run.discardAudio()
            return
        }
        val queued = submitInference(run) {
            val next = run.audio.poll() ?: return@submitInference
            try {
                if (run.inferenceError == null) {
                    val text = inference.transcribe(next)
                    if (text == null) {
                        run.inferenceError = "音声認識に失敗しました。"
                    } else {
                        run.text.append(text.trim())
                    }
                }
            } finally {
                inferenceBudget.release(next.size)
            }
        }
        if (!queued) run.discardAudio()
    }

    private fun submitInference(run: Run, task: () -> Unit): Boolean {
        return try {
            inference.submit {
                if (!run.aborted.get()) {
                    try {
                        task()
                    } catch (_: RuntimeException) {
                        run.inferenceError = "音声認識に失敗しました。"
                    } catch (_: LinkageError) {
                        run.inferenceError = "音声認識を利用できません。"
                    }
                }
            }
            true
        } catch (_: RejectedExecutionException) {
            run.inferenceError = "音声認識を利用できません。"
            false
        }
    }

    private fun publishMeter(run: Run, level: Float, samples: Int) {
        run.meter = Meter(level, samples.toFloat() / AudioCapture.SAMPLE_RATE)
        if (run.meterPending.compareAndSet(false, true)) {
            main.post(Runnable {
                run.meterPending.set(false)
                if (active === run && !run.processing && !run.aborted.get()) {
                    if (!run.ready) {
                        run.ready = true
                        onReady()
                    }
                    val meter = run.meter
                    onLevel(meter.level, meter.seconds)
                }
            })
        }
    }

    private fun complete(run: Run, text: String = "", error: String? = null) {
        if (!canContinue(run)) {
            Log.d("HaasDiag", "complete: canContinue=false run=${run::class.simpleName}")
            return
        }
        Log.d("HaasDiag", "complete: text=\"$text\" error=$error")
        active = null
        runs.decrementAndGet()
        main.remove(run.timeout)
        main.remove(run.checkLock)
        if (error == null) onResult(text) else onError(error)
    }

    private class HandlerMain : DictationMain {
        private val handler = Handler(Looper.getMainLooper())

        override fun post(task: Runnable, delayMs: Long) {
            handler.postDelayed(task, delayMs)
        }

        override fun remove(task: Runnable) {
            handler.removeCallbacks(task)
        }
    }

    private class EngineInference(private val context: Context) : DictationInference {
        override fun submit(task: () -> Unit) = HaasEngine.submit(task)
        override fun ensureLoaded(): Boolean = HaasEngine.isLoaded || HaasEngine.ensureLoaded(context).ok
        override fun transcribe(samples: ShortArray): String? =
            HaasEngine.transcribePcm16(samples).takeIf { it.ok }?.text
    }

    companion object {
        private val runs = AtomicInteger()
        val busy get() = runs.get() != 0 || micInUse.get()
        private const val LOCK_CHECK_MS = 100L
        private const val LOCKED_MESSAGE = "画面がロックされたため音声入力を中止しました。"
        private const val MAX_RECORDING_MS = 120_000L
        private const val MAX_SAMPLES = 120 * AudioCapture.SAMPLE_RATE
        private const val FRAME_SAMPLES = DictationSegments.FRAME_SAMPLES
        private const val METER_SAMPLES = FRAME_SAMPLES * 4

        private val captureThread = Executors.newSingleThreadExecutor { Thread(it, "HaasAudioCapture") }
        private val micInUse = AtomicBoolean()
        private val inferenceBudget = Semaphore(2 * MAX_SAMPLES)
    }
}
