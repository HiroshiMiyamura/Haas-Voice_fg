package com.studioyebisu.haasandroid

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CancellationException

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
            if (HaasEngine.ensureLoaded(app).ok) null else "モデルを確認できません。再度取得するか選び直してください"
        }
    }

    fun install(context: Context, uri: Uri?) {
        val app = context.applicationContext
        start(if (uri == null) "ダウンロード中" else "ファイルを確認中") { progress ->
            val file = ModelImport.install(app, uri, progress)
            if (HaasEngine.forceLoad(app, file).ok) null else "モデルを開けませんでした"
        }
    }

    companion object {
        val shared by lazy {
            val main = Handler(Looper.getMainLooper())
            ModelSetup(HaasEngine::submit) { main.post(it) }
        }
    }
}
