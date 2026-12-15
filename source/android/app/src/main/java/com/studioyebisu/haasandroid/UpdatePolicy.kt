package com.studioyebisu.haasandroid

internal data class UpdateSettings(val notices: Boolean = true)

internal object UpdatePolicy {
    private const val MAX_AGE_MS = 48L * 60 * 60 * 1000

    fun available(offer: AppRelease?, installed: Int, checked: Long, now: Long): AppRelease? =
        offer?.takeIf {
            checked > 0 && now >= checked && now - checked < MAX_AGE_MS &&
                it.versionCode > installed && ReleasePolicy.isValid(it)
        }
}
