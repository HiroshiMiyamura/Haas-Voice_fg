package com.studioyebisu.haasandroid

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

object HaasEngine {
    const val DEFAULT_THREADS = 6
    const val MODEL_FILENAME = "haas-ja-v1.5-ternary.safetensors"
    const val MODEL_URL =
        "https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/resolve/fcf26b08e09086a101995644c6d29cfc28cf9563/output/haas-ja-ternary.safetensors"
    const val EXPECTED_SHA256 =
        "7336e3c5430803d504587f0365b16488f444116f6c6b8f087c57ceb62f0ab1c7"
    const val EXPECTED_BYTES = 176_211_094L
    internal const val NOT_FOUND = "Model file not found"
    internal const val UNVERIFIED = "Model verification failed"
    internal const val LOAD_FAILED = "Model load failed"
    private const val ACTIVE_MODEL = "model.active"

    data class LoadResult(
        val ok: Boolean,
        val loadMs: Double = 0.0,
        val rssMb: Double = 0.0,
        val threads: Int = DEFAULT_THREADS,
        val modelName: String = "",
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
    private val slot = LoadedModel()

    internal val loadedVariant: ModelVariant? get() = slot.variant

    val isLoaded: Boolean get() = slot.variant != null

    val loadedModelName: String get() = slot.variant?.filename.orEmpty()

    @Volatile
    var lastLoadMs: Double = 0.0
        private set

    @Volatile
    var lastRssMb: Double = 0.0
        private set

    fun findModelFile(context: Context): File? =
        activeVariant(context)?.let { ModelPolicy.findManagedModelFile(context.filesDir, MODEL_FILENAME, EXPECTED_BYTES) }

    internal fun installedVariants(context: Context): Set<ModelVariant> =
        ModelVariant.entries.filterTo(mutableSetOf()) {
            ModelPolicy.findManagedModelFile(context.filesDir, MODEL_FILENAME, EXPECTED_BYTES) != null
        }

    internal fun activeVariant(saved: String?, installed: (ModelVariant) -> Boolean): ModelVariant? =
        ModelVariant.fromId(saved) ?: ModelVariant.V10_TERNARY.takeIf(installed)

    private fun activeVariant(context: Context): ModelVariant? =
        activeVariant(context.voicePrefs.getString(ACTIVE_MODEL, null)) {
            ModelPolicy.findManagedModelFile(context.filesDir, MODEL_FILENAME, EXPECTED_BYTES) != null
        }

    fun submit(task: () -> Unit) {
        executor.execute(task)
    }

    internal fun <T> onEngine(task: () -> T): T = executor.submit(Callable(task)).get()

    fun ensureLoaded(context: Context): LoadResult {
        synchronized(loadLock) {
            slot.variant?.let { loaded ->
                val rss = HaasNative.nativeGetRssMb().takeIf { it > 0.0 } ?: lastRssMb
                lastRssMb = rss
                return LoadResult(
                    ok = true,
                    loadMs = lastLoadMs,
                    rssMb = rss,
                    threads = DEFAULT_THREADS,
                    modelName = loaded.filename,
                )
            }
            val active = activeVariant(context) ?: return LoadResult(ok = false, error = NOT_FOUND)
            return activate(context, active)
        }
    }

    internal fun switchTo(context: Context, variant: ModelVariant): LoadResult {
        synchronized(loadLock) {
            return activate(context, variant)
        }
    }

    private fun activate(context: Context, variant: ModelVariant): LoadResult {
        val filesDir = context.filesDir
        val result = slot.switchTo(variant) { load(filesDir, it) }
        if (result.ok) context.voicePrefs.edit().putString(ACTIVE_MODEL, variant.id).apply()
        return result
    }

    private fun load(filesDir: File, variant: ModelVariant): LoadResult {
        val file = ModelPolicy.findManagedModelFile(filesDir, MODEL_FILENAME, EXPECTED_BYTES)
            ?: return LoadResult(ok = false, error = NOT_FOUND)
        return loadVerifiedLocked(filesDir, file, MODEL_FILENAME, EXPECTED_BYTES, "")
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
    ): LoadResult = loadVerifiedLocked(filesDir, file, MODEL_FILENAME, EXPECTED_BYTES, "")

    internal fun loadVerifiedLocked(
        filesDir: File,
        file: File,
        expectedFilename: String,
        expectedBytes: Long,
        expectedSha256: String,
        loader: (File) -> LoadResult = ::loadNativeFile,
    ): LoadResult {
        val verified = ModelPolicy.verifyManagedModelFile(
            filesDir = filesDir,
            candidate = file,
            expectedFilename = expectedFilename,
            expectedBytes = expectedBytes,
            expectedSha256 = expectedSha256,
        ) ?: return LoadResult(ok = false, error = UNVERIFIED)
        return loader(verified)
    }

    private fun loadNativeFile(file: File): LoadResult {
        return try {
            val res = JSONObject(HaasNative.nativeLoadModel(file.path, DEFAULT_THREADS))
            if (res.optBoolean("ok")) {
                lastLoadMs = res.optDouble("load_ms", 0.0)
                lastRssMb = res.optDouble("rss_mb", 0.0)
                LoadResult(
                    ok = true,
                    loadMs = lastLoadMs,
                    rssMb = lastRssMb,
                    threads = res.optInt("threads", DEFAULT_THREADS),
                    modelName = file.name,
                )
            } else {
                LoadResult(ok = false, error = LOAD_FAILED)
            }
        } catch (_: Exception) {
            LoadResult(ok = false, error = LOAD_FAILED)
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

internal class LoadedModel {
    @Volatile
    var variant: ModelVariant? = null
        private set

    fun switchTo(target: ModelVariant, load: (ModelVariant) -> HaasEngine.LoadResult): HaasEngine.LoadResult {
        val previous = variant
        val result = load(target)
        variant = when {
            result.ok -> target
            previous == null || previous == target || result.error != HaasEngine.LOAD_FAILED -> previous
            load(previous).ok -> previous
            else -> null
        }
        return result
    }
}
