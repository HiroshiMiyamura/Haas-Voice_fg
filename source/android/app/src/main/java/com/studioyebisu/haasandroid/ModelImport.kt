package com.studioyebisu.haasandroid

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection

internal object ModelImport {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private val redirectStatuses = setOf(301, 302, 303, 307, 308)

    fun install(
        context: Context,
        variant: ModelVariant?,
        source: Uri?,
        onProgress: (Int) -> Unit,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ): ModelVariant {
        removeInterruptedDownloads(context.filesDir)
        if (source != null && !ModelPolicy.isAllowedImportUri(source.scheme, source.authority)) {
            error("選択したファイルは読み込めません")
        }
        var connection: HttpsURLConnection? = null
        return try {
            checkNotCancelled(isCancelled)
            val installed = if (source != null) {
                ModelVariant.ofSize(declaredSize(context, source)) ?: error("モデルのサイズが一致しません")
            } else {
                variant?.takeIf { it.offered } ?: error("ダウンロード先が見つかりません")
            }
            val stream = if (source != null) {
                context.contentResolver.openInputStream(source) ?: error("ファイルを開けません")
            } else {
                connection = connect(installed, isCancelled)
                connection.inputStream
            }
            stream.use {
                verifiedCopy(
                    source = it,
                    target = File(context.filesDir, installed.filename),
                    length = installed.bytes,
                    hash = installed.sha256,
                    onProgress = onProgress,
                    isCancelled = isCancelled,
                )
            }
            installed
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            error(ModelPolicy.sanitizeErrorMessage(e.message, "モデルを取り込めませんでした"))
        } catch (_: SecurityException) {
            error("ファイルの読み取りを許可してください")
        } catch (_: IOException) {
            error(if (source == null) "通信状態と空き容量を確認してください" else "ファイルと空き容量を確認してください")
        } finally {
            connection?.disconnect()
        }
    }

    private fun declaredSize(context: Context, source: Uri): Long? =
        context.contentResolver.query(source, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }

    internal fun removeInterruptedDownloads(directory: File) {
        val partial = Regex("haas-?[0-9]+[.]part")
        directory.listFiles()?.forEach { if (partial.matches(it.name) && it.isFile) it.delete() }
    }

    internal fun verifiedCopy(
        source: InputStream,
        target: File,
        length: Long,
        hash: String,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
        onProgress: (Int) -> Unit,
    ): File {
        check(length > 0L) { "モデルのサイズが一致しません" }
        val parent = target.parentFile ?: error("保存先が見つかりません")
        if (!parent.exists()) parent.mkdirs()
        val file = File.createTempFile("haas", ".part", parent)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            var percent = -1
            file.outputStream().use { out ->
                while (true) {
                    checkNotCancelled(isCancelled)
                    val n = source.read(buffer)
                    if (n == -1) break
                    if (n !in 1..buffer.size) throw IOException("Invalid read length")
                    bytes += n
                    check(bytes <= length) { "モデルのサイズが一致しません" }
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    val current = (bytes * 100 / length).toInt()
                    if (percent != current) {
                        percent = current
                        onProgress(current)
                    }
                }
                out.fd.sync()
            }
            checkNotCancelled(isCancelled)
            val actual = ModelPolicy.toHex(digest.digest())
            val hashMatches = MessageDigest.isEqual(
                actual.toByteArray(Charsets.US_ASCII),
                hash.toByteArray(Charsets.US_ASCII),
            )
            check(bytes == length && hashMatches) { "指定のHaas-jaモデルと一致しません" }
            checkNotCancelled(isCancelled)
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally {
            file.delete()
        }
    }

    private fun connect(variant: ModelVariant, isCancelled: () -> Boolean): HttpsURLConnection {
        var uri = variant.downloadUri ?: error("ダウンロード先が見つかりません")
        check(ModelPolicy.isAllowedInitialUri(uri)) { "安全な接続を確認できません" }
        var redirectsRemaining = ModelPolicy.MAX_REDIRECTS
        while (true) {
            checkNotCancelled(isCancelled)
            val conn = (uri.toURL().openConnection() as? HttpsURLConnection)
                ?: error("安全な接続を確認できません")
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.useCaches = false
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept-Encoding", "identity")
            var keep = false
            try {
                when (conn.responseCode) {
                    200 -> {
                        val contentLength = conn.contentLengthLong
                        if (contentLength >= 0L && contentLength != variant.bytes) {
                            error("モデルのサイズが一致しません")
                        }
                        keep = true
                        return conn
                    }
                    in redirectStatuses -> {
                        if (redirectsRemaining == 0) error("ダウンロード先が見つかりません")
                        val next = ModelPolicy.resolveRedirectUri(uri, conn.getHeaderField("Location"))
                            ?: error("安全な接続を確認できません")
                        uri = next
                        redirectsRemaining--
                    }
                    else -> throw IOException()
                }
            } finally {
                if (!keep) conn.disconnect()
            }
        }
    }

    private fun checkNotCancelled(isCancelled: () -> Boolean) {
        if (isCancelled() || Thread.currentThread().isInterrupted) {
            throw CancellationException("Model import cancelled")
        }
    }
}
