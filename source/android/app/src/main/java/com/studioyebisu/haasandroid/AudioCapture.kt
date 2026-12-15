package com.studioyebisu.haasandroid

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process

internal interface DictationAudioInput : AutoCloseable {
    fun read(buffer: ShortArray, offset: Int, count: Int): Int
    fun readBuffered(buffer: ShortArray, offset: Int, count: Int): Int = 0
}

internal class AudioCapture private constructor(private val recorder: AudioRecord) : DictationAudioInput {
    override fun read(buffer: ShortArray, offset: Int, count: Int): Int =
        recorder.read(buffer, offset, count, AudioRecord.READ_NON_BLOCKING)

    override fun readBuffered(buffer: ShortArray, offset: Int, count: Int) = read(buffer, offset, count)

    override fun close() {
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } finally {
            recorder.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        @SuppressLint("MissingPermission")
        fun open(): DictationAudioInput {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (_: SecurityException) {
            }
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minBuffer > 0)
            for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                val recorder = try {
                    AudioRecord(
                        source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer * 2, SAMPLE_RATE),
                    )
                } catch (_: IllegalArgumentException) {
                    continue
                }
                var started = false
                try {
                    if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                        recorder.startRecording()
                        started = recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
                        if (started) return AudioCapture(recorder)
                    }
                } catch (_: IllegalStateException) {
                } finally {
                    if (!started) recorder.release()
                }
            }
            error("AudioRecord could not start")
        }
    }
}
