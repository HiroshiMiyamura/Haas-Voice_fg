package com.studioyebisu.haasandroid

import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class ReleasePolicyTest {
    private val sha256 = "0123456789abcdef".repeat(4)
    private val fields = mapOf("versionCode" to "3", "versionName" to "0.2.1", "size" to "1", "sha256" to sha256)
    private val release = AppRelease(3, "0.2.1", 1, sha256)

    @Test fun manifestAcceptsBoundariesAndExtraFields() {
        assertEquals(release, ReleasePolicy.fromManifest(fields + ("notes" to "ignored")))
        assertEquals(
            release.copy(versionCode = Int.MAX_VALUE, size = 67_108_864L),
            ReleasePolicy.fromManifest(fields + mapOf("versionCode" to "2147483647", "size" to "67108864")),
        )
    }

    @Test fun rejectsMissingAndMalformedManifestFields() {
        for (field in fields.keys) {
            assertThrows(IllegalArgumentException::class.java) { ReleasePolicy.fromManifest(fields - field) }
        }
        val malformed = mapOf(
            "versionCode" to listOf("0", "-1", "2147483648", "3.0", "3e0"),
            "versionName" to listOf("0.2", "v0.2.1", "0.02.1", "0.2.1-rc.1", "0.2.1+build", "0.2.1/../other"),
            "size" to listOf("0", "-1", "67108865", "1.0", "1e0", "9223372036854775808"),
            "sha256" to listOf(sha256.uppercase(), sha256.dropLast(1), "g" + sha256.drop(1)),
        )
        for ((field, values) in malformed) {
            for (value in values) {
                assertThrows("$field=$value", IllegalArgumentException::class.java) {
                    ReleasePolicy.fromManifest(fields + (field to value))
                }
            }
        }
    }

    @Test fun withdrawnReleaseIsNeverOfferedEvenIfMetadataIsPresent() {
        val status = mapOf("status" to "suspended")
        assertNull(ReleasePolicy.fromManifest(status))
        assertNull(ReleasePolicy.fromManifest(fields + status))
        assertEquals(release, ReleasePolicy.fromManifest(fields + ("status" to "available")))
        assertThrows(IllegalArgumentException::class.java) {
            ReleasePolicy.fromManifest(fields + ("status" to "something else"))
        }
    }

    @Test fun metadataCannotSetTheDownloadAddressOrTriggerAnInstall() {
        assertEquals("https://yebisu0529-ship-it.github.io/Haas-Voice/release.json", ReleasePolicy.MANIFEST)
        assertEquals(release, ReleasePolicy.fromManifest(fields + ("url" to "https://invalid.example/file")))
    }

    @Test fun boundedStreamHonoursTheLimitAndCancellation() {
        val data = ByteArray(ReleasePolicy.MANIFEST_LIMIT) { 75 }
        assertArrayEquals(data, ReleaseClient.readBounded(data.inputStream()) { false })
        assertThrows(IOException::class.java) {
            ReleaseClient.readBounded((data + 1.toByte()).inputStream()) { false }
        }
        var count = 0
        assertThrows(CancellationException::class.java) {
            ReleaseClient.readBounded(data.inputStream()) { ++count > 1 }
        }
    }
}
