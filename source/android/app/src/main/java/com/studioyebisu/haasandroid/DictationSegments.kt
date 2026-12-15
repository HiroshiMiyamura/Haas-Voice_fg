package com.studioyebisu.haasandroid

import kotlin.math.sqrt

internal class DictationSegments(private val emit: (ShortArray) -> Unit) {
    private val buffer = ShortArray(MAX_SEGMENT_SAMPLES)
    private val levels = DoubleArray(MAX_SEGMENT_SAMPLES / FRAME_SAMPLES)
    private var size = 0
    private var frameCount = 0
    private var lastVoiceEnd = 0
    private var threshold = DEFAULT_RMS
    private var peak = 0.0
    private val edge get() = if (peak < DEFAULT_RMS * 2 && threshold < DEFAULT_RMS)
        SOFT_EDGE_SAMPLES else EDGE_SAMPLES

    fun append(frame: ShortArray, count: Int): Float {
        require(count in 1..FRAME_SAMPLES)
        if (size + count > buffer.size || frameCount == levels.size) finish()
        var sum = 0.0
        var sumSquares = 0.0
        for (index in 0 until count) {
            val sample = frame[index].toDouble()
            sum += sample
            sumSquares += sample * sample
        }
        val mean = sum / count
        val rms = sqrt((sumSquares / count - mean * mean).coerceAtLeast(0.0))
        frame.copyInto(buffer, size, endIndex = count)
        size += count
        levels[frameCount++] = rms
        peak = maxOf(peak, rms)
        if (frameCount % 10 == 0) threshold = voiceThreshold()
        if (rms >= threshold) {
            lastVoiceEnd = size
        } else if (lastVoiceEnd >= MIN_SEGMENT_SAMPLES && size - lastVoiceEnd >= maxOf(PAUSE_SAMPLES, edge)) {
            finish()
        }
        return (rms / 6_000.0).toFloat().coerceIn(0f, 1f)
    }

    private fun voiceThreshold(): Double {
        val sorted = levels.copyOf(frameCount).apply { sort() }
        return (sorted[frameCount / 10] * 3.5).coerceIn(MIN_RMS, DEFAULT_RMS)
    }

    fun finish() {
        if (frameCount == 0) return
        threshold = voiceThreshold()
        var first = size
        var last = 0
        var run = 0
        var longestRun = 0
        var active = 0
        for (i in 0 until frameCount) {
            val rms = levels[i]
            if (rms < threshold) {
                run = 0
                continue
            }
            val start = i * FRAME_SAMPLES
            first = minOf(first, start)
            last = minOf(size, start + FRAME_SAMPLES)
            run += last - start
            active += last - start
            longestRun = maxOf(longestRun, run)
        }
        if (active >= MIN_VOICE_SAMPLES && longestRun >= MIN_RUN_SAMPLES) {
            emit(buffer.copyOfRange(maxOf(0, first - edge), minOf(size, last + edge)))
        }
        val keepFrames = minOf((size - last) / FRAME_SAMPLES, EDGE_SAMPLES / FRAME_SAMPLES)
        val keep = keepFrames * FRAME_SAMPLES
        buffer.copyInto(buffer, 0, size - keep, size)
        levels.copyInto(levels, 0, frameCount - keepFrames, frameCount)
        size = keep
        frameCount = keepFrames
        lastVoiceEnd = 0
        threshold = DEFAULT_RMS
        peak = 0.0
    }

    companion object {
        private const val RATE = AudioCapture.SAMPLE_RATE
        const val FRAME_SAMPLES = RATE / 50
        private const val EDGE_SAMPLES = RATE * 3 / 10
        private const val SOFT_EDGE_SAMPLES = RATE * 2
        private const val PAUSE_SAMPLES = RATE * 55 / 100
        private const val MIN_VOICE_SAMPLES = RATE * 8 / 100
        private const val MIN_RUN_SAMPLES = RATE * 6 / 100
        private const val MIN_SEGMENT_SAMPLES = RATE * 6
        private const val MAX_SEGMENT_SAMPLES = RATE * 24
        private const val MIN_RMS = 8.0
        private const val DEFAULT_RMS = 120.0
    }
}
