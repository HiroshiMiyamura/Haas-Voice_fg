package com.studioyebisu.haasandroid

internal data class AppRelease(val versionCode: Int, val versionName: String, val size: Long, val sha256: String)

internal object ReleasePolicy {
    const val SITE = "https://yebisu0529-ship-it.github.io/Haas-Voice/"
    const val MANIFEST = SITE + "release.json"
    const val MANIFEST_LIMIT = 4096
    private const val APK_LIMIT = 64L * 1024 * 1024
    private val versionNamePattern = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)")
    private val integerPattern = Regex("[1-9][0-9]*")
    private val sha256Pattern = Regex("[0-9a-f]{64}")

    fun fromManifest(fields: Map<String, String>): AppRelease? {
        when (fields["status"]) {
            "suspended" -> return null
            "available", null -> Unit
            else -> throw IllegalArgumentException("Invalid release status")
        }
        val code = fields["versionCode"]?.takeIf(integerPattern::matches)?.toIntOrNull()
        val size = fields["size"]?.takeIf(integerPattern::matches)?.toLongOrNull()
        requireNotNull(code) { "Invalid release version code" }
        requireNotNull(size) { "Invalid release APK size" }
        return AppRelease(code, fields["versionName"].orEmpty(), size, fields["sha256"].orEmpty()).also {
            require(isValid(it)) { "Invalid release metadata" }
        }
    }

    fun isValid(release: AppRelease): Boolean =
        release.versionCode > 0 && release.versionName.length <= 32 && versionNamePattern.matches(release.versionName) &&
            release.size in 1..APK_LIMIT && sha256Pattern.matches(release.sha256)
}
