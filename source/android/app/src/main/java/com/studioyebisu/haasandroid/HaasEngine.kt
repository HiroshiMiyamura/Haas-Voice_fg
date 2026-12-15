package com.studioyebisu.haasandroid

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

object HaasEngine {
    const val MODEL_FILENAME = "haas-ja-ternary.safetensors"
    const val MODEL_URL =
        "https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary/resolve/main/haas-ja-ternary.safetensors"
    const val EXPECTED_SHA256 =
        "d213d05ce39b86a345ed165eec036d3620b040c0945ca66508297b98d3b5d84f"
    const val EXPECTED_BYTES = 174_627_045L
    const val DEFAULT_THREADS = 6

    data class LoadResult(
        val ok: Boolean,
        val loadMs: Double = 0.0,
        val rssMb: Double = 0.0,
        val threads: Int = DEFAULT_THREADS,
        val modelName: String = MODEL_FILENAME,
        val error: String = "",
    )

    data class TranscribeResult(
        val ok: Boolean,
        val text: String = "",
        val audioSec: Double = 0.0,
        val elapsedMs: Double = 0.0,
        val rtfX: Double = 0.0,
        val rssMb: Double = 0.0,
        val error: String = "",
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val loadLock = Any()

    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var lastLoadMs: Double = 0.0
        private set

    @Volatile
    var lastRssMb: Double = 0.0
        private set

    @Volatile
    var loadedModelName: String = MODEL_FILENAME
        private set

    fun findModelFile(context: Context): File? {
        val filesDir = context.filesDir
        return ModelPolicy.findManagedModelFile(filesDir, MODEL_FILENAME, EXPECTED_BYTES)
    }

    fun submit(task: () -> Unit) {
        executor.execute(task)
    }

    fun ensureLoaded(context: Context): LoadResult {
        synchronized(loadLock) {
            if (isLoaded) {
                val rss = HaasNative.nativeGetRssMb().takeIf { it > 0.0 } ?: lastRssMb
                lastRssMb = rss
                return LoadResult(
                    ok = true,
                    loadMs = lastLoadMs,
                    rssMb = rss,
                    threads = DEFAULT_THREADS,
                    modelName = loadedModelName,
                )
            }
            val filesDir = context.filesDir
            val file = ModelPolicy.findManagedModelFile(filesDir, MODEL_FILENAME, EXPECTED_BYTES)
                ?: return LoadResult(ok = false, error = "Model file not found")
            return loadVerifiedLocked(filesDir, file)
        }
    }

    fun forceLoad(context: Context, file: File): LoadResult {
        synchronized(loadLock) {
            val filesDir = context.filesDir
            return loadVerifiedLocked(filesDir, file)
        }
    }

    internal fun loadVerifiedLocked(
        filesDir: File,
        file: File,
        expectedFilename: String = MODEL_FILENAME,
        expectedBytes: Long = EXPECTED_BYTES,
        expectedSha256: String = EXPECTED_SHA256,
        loader: (File) -> LoadResult = ::loadNativeFile,
    ): LoadResult {
        val verified = ModelPolicy.verifyManagedModelFile(
            filesDir = filesDir,
            candidate = file,
            expectedFilename = expectedFilename,
            expectedBytes = expectedBytes,
            expectedSha256 = expectedSha256,
        ) ?: return LoadResult(ok = false, error = "Model verification failed")
        return loader(verified)
    }

    private fun loadNativeFile(file: File): LoadResult {
        return try {
            val res = JSONObject(HaasNative.nativeLoadModel(file.path, DEFAULT_THREADS))
            if (res.optBoolean("ok")) {
                isLoaded = true
                lastLoadMs = res.optDouble("load_ms", 0.0)
                lastRssMb = res.optDouble("rss_mb", 0.0)
                loadedModelName = file.name
                LoadResult(
                    ok = true,
                    loadMs = lastLoadMs,
                    rssMb = lastRssMb,
                    threads = res.optInt("threads", DEFAULT_THREADS),
                    modelName = file.name,
                )
            } else {
                isLoaded = false
                LoadResult(ok = false, error = "Model load failed")
            }
        } catch (_: Exception) {
            isLoaded = false
            LoadResult(ok = false, error = "Model load failed")
        }
    }

    fun transcribePcm16(samples: ShortArray): TranscribeResult {
        if (!isLoaded) {
            return TranscribeResult(ok = false, error = "Model not loaded")
        }
        return try {
            val res = JSONObject(HaasNative.nativeTranscribePcm16(samples))
            if (res.optBoolean("ok")) {
                val rss = res.optDouble("rss_mb", 0.0)
                if (rss > 0.0) lastRssMb = rss
                TranscribeResult(
                    ok = true,
                    text = res.optString("text", ""),
                    audioSec = res.optDouble("audio_sec", 0.0),
                    elapsedMs = res.optDouble("elapsed_ms", 0.0),
                    rtfX = res.optDouble("rtf_x", 0.0),
                    rssMb = rss,
                )
            } else {
                TranscribeResult(ok = false, error = "Transcription error")
            }
        } catch (_: Exception) {
            TranscribeResult(ok = false, error = "Transcription error")
        }
    }
}
