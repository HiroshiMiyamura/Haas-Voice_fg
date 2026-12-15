package com.studioyebisu.haasandroid

import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    private val release = AppRelease(31, "0.3.1", 6_000_000, "a".repeat(64))

    @Test fun defaultIsNotificationOnly() {
        assertTrue(UpdateSettings().notices)
        assertFalse(UpdateSettings(notices = false).notices)
    }

    @Test fun offersOnlyValidNewerVersions() {
        assertEquals(release, UpdatePolicy.available(release, 30, 1L, 1L))
        assertNull(UpdatePolicy.available(null, 30, 1L, 1L))
        assertNull(UpdatePolicy.available(release, 31, 1L, 1L))
        assertNull(UpdatePolicy.available(release, 32, 1L, 1L))
        assertNull(UpdatePolicy.available(release.copy(sha256 = ""), 30, 1L, 1L))
        assertNull(UpdatePolicy.available(release.copy(versionName = "1234567890".repeat(4) + ".1.2"), 30, 1L, 1L))
    }

    @Test fun cacheExpiresAndRejectsClockChanges() {
        val ttl = 48 * 60 * 60 * 1000L
        assertEquals(release, UpdatePolicy.available(release, 30, 1, ttl))
        assertNull(UpdatePolicy.available(release, 30, 1, ttl + 1))
        assertNull(UpdatePolicy.available(release, 30, 0, 1))
        assertNull(UpdatePolicy.available(release, 30, 10, 9))
    }
}
