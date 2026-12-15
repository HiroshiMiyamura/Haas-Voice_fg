package com.studioyebisu.haasandroid

import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.Locale

internal object ModelPolicy {
    const val MAX_REDIRECTS = 5
    val modelUri: URI = URI(HaasEngine.MODEL_URL)

    private const val HEX = "0123456789abcdef"
    private const val BUFFER_BYTES = 64 * 1024
    private val cdnLfsHost = Regex("^cdn-lfs(?:-[a-z0-9]+)*\\.(?:huggingface\\.co|hf\\.co)$")
    private val xetHubHost = Regex("^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.xethub\\.hf\\.co$")
    private val contentAuthority = Regex("^(?:[0-9]+@)?[A-Za-z0-9._-]+$")
    private val sha256Pattern = Regex("^[0-9a-f]{64}$")
    private val allowedMessages = setOf(
        "モデルのサイズが一致しません", "指定のHaas-jaモデルと一致しません", "保存先が見つかりません",
        "ファイルの読み取りを許可してください", "選択したファイルは読み込めません", "ファイルを開けません",
        "安全な接続を確認できません", "ダウンロード先が見つかりません", "通信状態と空き容量を確認してください",
        "ファイルと空き容量を確認してください", "モデルを開けません。再度選択してください", "モデルを開けませんでした",
    )

    fun isAllowedInitialUri(uri: URI): Boolean {
        if (!hasTrustedHttpsAuthority(uri, expectedHost = "huggingface.co")) return false
        return uri.rawPath == modelUri.rawPath && uri.rawQuery == null
    }

    fun isAllowedRedirectUri(uri: URI): Boolean {
        val host = trustedHttpsHost(uri) ?: return false
        return host == "huggingface.co" || host == "us.aws.cdn.hf.co" ||
            cdnLfsHost.matches(host) || xetHubHost.matches(host)
    }

    fun resolveRedirectUri(current: URI, location: String?): URI? {
        if (location.isNullOrBlank() || location.contains('\r') || location.contains('\n')) return null
        val resolved = try {
            current.resolve(location.trim())
        } catch (_: IllegalArgumentException) {
            return null
        }
        return resolved.takeIf(::isAllowedRedirectUri)
    }

    fun isAllowedImportUri(scheme: String?, authority: String?): Boolean {
        if (!scheme.equals("content", ignoreCase = true)) return false
        val value = authority?.trim() ?: return false
        return value.isNotEmpty() && !value.contains("..") && contentAuthority.matches(value)
    }

    fun isManagedModelFile(
        filesDir: File,
        candidate: File,
        expectedFilename: String = HaasEngine.MODEL_FILENAME,
    ): Boolean {
        return try {
            if (!filesDir.isDirectory || Files.isSymbolicLink(filesDir.toPath())) return false
            val candidatePath = candidate.toPath()
            if (Files.isSymbolicLink(candidatePath)) return false
            if (!Files.isRegularFile(candidatePath, LinkOption.NOFOLLOW_LINKS)) return false
            val canonicalDir = filesDir.canonicalFile
            val canonicalCandidate = candidate.canonicalFile
            canonicalCandidate.parentFile == canonicalDir && canonicalCandidate.name == expectedFilename
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun findManagedModelFile(
        filesDir: File,
        expectedFilename: String = HaasEngine.MODEL_FILENAME,
        expectedBytes: Long = HaasEngine.EXPECTED_BYTES,
    ): File? {
        if (expectedBytes <= 0L) return null
        val candidate = File(filesDir, expectedFilename)
        if (!isManagedModelFile(filesDir, candidate, expectedFilename)) return null
        if (candidate.length() != expectedBytes) return null
        return try {
            candidate.canonicalFile
        } catch (_: IOException) {
            null
        }
    }

    fun verifyManagedModelFile(
        filesDir: File,
        candidate: File,
        expectedFilename: String = HaasEngine.MODEL_FILENAME,
        expectedBytes: Long = HaasEngine.EXPECTED_BYTES,
        expectedSha256: String = HaasEngine.EXPECTED_SHA256,
    ): File? {
        if (expectedBytes <= 0L || !sha256Pattern.matches(expectedSha256)) return null
        if (!isManagedModelFile(filesDir, candidate, expectedFilename)) return null
        return try {
            val canonical = candidate.canonicalFile
            if (canonical.length() != expectedBytes) return null
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            canonical.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > expectedBytes) return null
                    digest.update(buffer, 0, count)
                }
            }
            if (total != expectedBytes) return null
            val actual = toHex(digest.digest())
            if (MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), expectedSha256.toByteArray(Charsets.US_ASCII))) {
                canonical
            } else {
                null
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    fun sanitizeErrorMessage(message: String?, fallback: String): String =
        message?.takeIf { it in allowedMessages } ?: fallback

    internal fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            append(HEX[value ushr 4])
            append(HEX[value and 0x0f])
        }
    }

    private fun hasTrustedHttpsAuthority(uri: URI, expectedHost: String): Boolean =
        trustedHttpsHost(uri) == expectedHost

    private fun trustedHttpsHost(uri: URI): String? {
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.rawFragment != null || uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host.isEmpty() || host.endsWith(".")) return null
        val authority = uri.rawAuthority ?: return null
        if (!authority.equals(host, ignoreCase = true) && !authority.equals("$host:443", ignoreCase = true)) {
            return null
        }
        return host
    }
}
