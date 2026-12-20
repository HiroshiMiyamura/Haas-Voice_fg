package com.studioyebisu.haasandroid

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

internal class ModelSetup(
    private val execute: (() -> Unit) -> Unit,
    private val dispatch: (() -> Unit) -> Unit,
) {
    internal data class Status(val busy: Boolean = false, val label: String? = null, val progress: Int = 0)

    @Volatile
    var status = Status()
        private set
    private val listeners = mutableSetOf<() -> Unit>()

    fun attach(listener: () -> Unit) {
        listeners.add(listener)
        listener()
    }

    fun detach(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun update(next: Status) {
        status = next
        listeners.toList().forEach { it() }
    }

    fun start(label: String?, work: ((Int) -> Unit) -> String?): Boolean {
        if (status.busy) return false
        update(Status(true, label))
        execute {
            val error = try {
                work { percent -> dispatch { update(Status(true, label, percent)) } }
            } catch (_: CancellationException) {
                "モデルの取り込みをキャンセルしました"
            } catch (error: IllegalStateException) {
                ModelPolicy.sanitizeErrorMessage(error.message, "モデルを取り込めませんでした")
            } catch (_: Exception) {
                "モデルを取り込めませんでした"
            }
            dispatch { update(Status(label = error)) }
        }
        return true
    }

    fun prepare(context: Context) {
        val app = context.applicationContext
        if (status.busy || HaasEngine.isLoaded || HaasEngine.findModelFile(app) == null) return
        start(null) {
            if (HaasEngine.onEngine { HaasEngine.ensureLoaded(app) }.ok) null else "モデルを確認できません。再度取得するか選び直してください"
        }
    }

    fun download(context: Context, variant: ModelVariant): Boolean =
        install(context, variant, null, "「${variant.title}」をダウンロード中")

    fun import(context: Context, uri: Uri): Boolean = install(context, null, uri, "ファイルを確認中")

    fun switch(context: Context, variant: ModelVariant): Boolean {
        val app = context.applicationContext
        return start(switching(variant)) { activate(app, variant) }
    }

    private fun install(context: Context, variant: ModelVariant?, uri: Uri?, label: String): Boolean {
        val app = context.applicationContext
        return start(label) { progress ->
            val installed = ModelImport.install(app, variant, uri, progress)
            dispatch { update(Status(true, switching(installed))) }
            activate(app, installed)
        }
    }

    private fun activate(app: Context, variant: ModelVariant): String? {
        val result = HaasEngine.onEngine { HaasEngine.switchTo(app, variant) }
        return if (result.ok) null else failure(variant, result.error, HaasEngine.loadedVariant)
    }

    companion object {
        val shared by lazy {
            val main = Handler(Looper.getMainLooper())
            val worker = Executors.newSingleThreadExecutor()
            ModelSetup({ worker.execute(it) }) { main.post(it) }
        }

        private fun switching(variant: ModelVariant) = "「${variant.title}」に切り替え中"

        internal fun failure(target: ModelVariant, error: String, current: ModelVariant?): String {
            val reason = if (error == HaasEngine.LOAD_FAILED) {
                "「${target.title}」を開けませんでした"
            } else {
                "「${target.title}」のファイルを確認できません。再取得してください"
            }
            return if (current == null || current == target) reason else "$reason。「${current.title}」を使い続けます"
        }
    }
}
