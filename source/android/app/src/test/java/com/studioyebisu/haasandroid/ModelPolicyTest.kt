package com.studioyebisu.haasandroid

import java.io.File
import java.net.URI
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelPolicyTest {
    @get:Rule val files = TemporaryFolder()

    private val modelName = ModelVariant.V15_TERNARY.filename
    private val validBytes = "abc".toByteArray()
    private val validHash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun allowsOnlyFixedHttpsRepositoryAndTrustedHuggingFaceDeliveryRedirects() {
        val repo = "huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/resolve"
        val pinned = "https://$repo/fcf26b08e09086a101995644c6d29cfc28cf9563/output"
        assertTrue(ModelPolicy.isAllowedInitialUri(URI("$pinned/haas-ja-ternary.safetensors")))
        assertTrue(ModelPolicy.isAllowedInitialUri(URI("$pinned/haas-ja-q4.safetensors")))
        for (badInitial in listOf(
            "http://$repo/fcf26b08e09086a101995644c6d29cfc28cf9563/output/haas-ja-q4.safetensors",
            "https://$repo/main/output/haas-ja-q4.safetensors",
            "https://$repo/fcf26b08e09086a101995644c6d29cfc28cf9563/output/other.safetensors",
            "https://huggingface.co/StudioYebisu-ship-it/Haas-ja-v1.0-Ternary/resolve/main/haas-ja-ternary.safetensors",
            "https://huggingface.co/other/repo/resolve/fcf26b08e09086a101995644c6d29cfc28cf9563/output/haas-ja-q4.safetensors",
            "$pinned/haas-ja-q4.safetensors?download=true",
            "$pinned/haas-ja-q4.safetensors#frag",
            "https://cdn-lfs.hf.co/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/resolve/fcf26b08e09086a101995644c6d29cfc28cf9563/output/haas-ja-q4.safetensors",
        )) {
            assertFalse(badInitial, ModelPolicy.isAllowedInitialUri(URI(badInitial)))
        }

        val base = URI("$pinned/haas-ja-q4.safetensors")
        for (allowedRedirect in listOf(
            "/api/resolve-cache/models/StudioYebisu-ship-it/Haas-ja-v1.5-Ternary-4bit/blob",
            "https://huggingface.co:443/api/resolve-cache/blob",
            "https://cdn-lfs.hf.co/repos/blob?sig=1",
            "https://cdn-lfs-us-1.hf.co/repos/blob",
            "https://cdn-lfs-eu-1.huggingface.co/repos/blob",
            "https://cdn-lfs.huggingface.co:443/repos/blob",
            "https://cas-bridge.xethub.hf.co/xet-bridge-us/blob?X-Amz-Signature=1",
            "https://transfer.xethub.hf.co/blob",
            "https://us.aws.cdn.hf.co/xet-bridge-us/blob?download=1",
        )) {
            assertNotNull(allowedRedirect, ModelPolicy.resolveRedirectUri(base, allowedRedirect))
        }

        for (blockedRedirect in listOf(
            "",
            "   ",
            "http://huggingface.co/blob",
            "http://cdn-lfs.hf.co/blob",
            "https://huggingface.co:8443/blob",
            "https://huggingface.co./blob",
            "https://huggingface.co.evil.example/blob",
            "https://cdn-lfs.hf.co.evil.example/blob",
            "https://evil.xethub.hf.co.evil.example/blob",
            "https://a.b.xethub.hf.co/blob",
            "https://evil.huggingface.co/blob",
            "https://evil.hf.co/blob",
            "https://us.aws.cdn.hf.co.evil.example/blob",
            "https://us.aws.cdn.hf.co@evil.example/blob",
            "https://evil.example/blob",
            "https://s3.amazonaws.com/bucket/blob",
            "https://github.com/org/repo/blob",
            "//evil.example/blob",
            "https://evil.example@huggingface.co/blob",
            "https://huggingface.co@evil.example/blob",
            "https://cdn-lfs.hf.co/blob#fragment",
            "file:///data/local/tmp/haas-ja-ternary.safetensors",
            "content://com.android.externalstorage.documents/document/primary:model",
            "https://cdn-lfs.hf.co/blob\r\nX-Injected: 1",
        )) {
            assertNull(blockedRedirect, ModelPolicy.resolveRedirectUri(base, blockedRedirect))
        }
    }

    @Test fun allowsOnlySafContentUrisForLocalImport() {
        assertTrue(ModelPolicy.isAllowedImportUri("content", "com.android.externalstorage.documents"))
        assertTrue(ModelPolicy.isAllowedImportUri("content", "com.android.providers.downloads.documents"))
        assertTrue(ModelPolicy.isAllowedImportUri("content", "10@com.android.externalstorage.documents"))

        for ((scheme, authority) in listOf(
            "file" to "",
            "file" to "localhost",
            "http" to "huggingface.co",
            "https" to "huggingface.co",
            "android.resource" to "com.studioyebisu.haasandroid",
            "data" to "text/plain",
            null to "com.android.externalstorage.documents",
            "content" to null,
            "content" to "",
            "content" to "   ",
            "content" to "evil/../../etc",
            "content" to "user@evil.example",
            "content" to "com.android..documents",
        )) {
            assertFalse("$scheme://$authority", ModelPolicy.isAllowedImportUri(scheme, authority))
        }
    }

    @Test fun rejectsSameSizeCorruptedModelBeforeNativeLoad() {
        val internalDir = files.newFolder("files")
        val corrupted = File(internalDir, modelName).apply { writeBytes("abd".toByteArray()) }
        assertEquals(validBytes.size.toLong(), corrupted.length())

        assertNull(
            ModelPolicy.verifyManagedModelFile(
                filesDir = internalDir,
                candidate = corrupted,
                expectedFilename = modelName,
                expectedBytes = validBytes.size.toLong(),
                expectedSha256 = validHash,
            ),
        )

        var nativeCalled = false
        val result = HaasEngine.loadVerifiedLocked(
            filesDir = internalDir,
            file = corrupted,
            expectedFilename = modelName,
            expectedBytes = validBytes.size.toLong(),
            expectedSha256 = validHash,
        ) {
            nativeCalled = true
            HaasEngine.LoadResult(ok = true)
        }
        assertFalse(result.ok)
        assertFalse(nativeCalled)
    }

    @Test fun rejectsExternalAndTraversalLocalModelLoadsEvenWithValidContent() {
        val internalDir = files.newFolder("files")
        val externalDir = files.newFolder("external")
        val externalModel = File(externalDir, modelName).apply { writeBytes(validBytes) }
        val traversalCandidate = File(internalDir, "../external/$modelName")
        val nestedDir = File(internalDir, "nested").apply { mkdirs() }
        val nestedModel = File(nestedDir, modelName).apply { writeBytes(validBytes) }
        val renamedModel = File(internalDir, "other.safetensors").apply { writeBytes(validBytes) }

        assertNull(ModelPolicy.findManagedModelFile(internalDir, modelName, validBytes.size.toLong()))

        for (rejected in listOf(externalModel, traversalCandidate, nestedModel, renamedModel)) {
            var nativeCalled = false
            val result = HaasEngine.loadVerifiedLocked(
                filesDir = internalDir,
                file = rejected,
                expectedFilename = modelName,
                expectedBytes = validBytes.size.toLong(),
                expectedSha256 = validHash,
            ) {
                nativeCalled = true
                HaasEngine.LoadResult(ok = true)
            }
            assertFalse(rejected.path, result.ok)
            assertFalse(rejected.path, nativeCalled)
        }
    }

    @Test fun rejectsSymlinkInsideInternalStorageWhenSupported() {
        val internalDir = files.newFolder("files")
        val externalDir = files.newFolder("external")
        val externalModel = File(externalDir, modelName).apply { writeBytes(validBytes) }
        val symlink = File(internalDir, modelName)
        val created = try {
            Files.createSymbolicLink(symlink.toPath(), externalModel.toPath())
            true
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: java.io.IOException) {
            false
        }
        if (!created) return

        assertNull(ModelPolicy.findManagedModelFile(internalDir, modelName, validBytes.size.toLong()))
        var nativeCalled = false
        val result = HaasEngine.loadVerifiedLocked(
            filesDir = internalDir,
            file = symlink,
            expectedFilename = modelName,
            expectedBytes = validBytes.size.toLong(),
            expectedSha256 = validHash,
        ) {
            nativeCalled = true
            HaasEngine.LoadResult(ok = true)
        }
        assertFalse(result.ok)
        assertFalse(nativeCalled)
    }

    @Test fun loadsVerifiedInternalModelFile() {
        val internalDir = files.newFolder("files")
        val validModel = File(internalDir, modelName).apply { writeBytes(validBytes) }

        assertEquals(
            validModel.canonicalFile,
            ModelPolicy.findManagedModelFile(internalDir, modelName, validBytes.size.toLong()),
        )

        var loadedPath: File? = null
        val result = HaasEngine.loadVerifiedLocked(
            filesDir = internalDir,
            file = validModel,
            expectedFilename = modelName,
            expectedBytes = validBytes.size.toLong(),
            expectedSha256 = validHash,
        ) {
            loadedPath = it
            HaasEngine.LoadResult(ok = true, modelName = it.name)
        }
        assertTrue(result.ok)
        assertEquals(validModel.canonicalFile, loadedPath)
    }

    @Test fun sanitizesUrlsPathsAndPersonalIdentifiersFromErrors() {
        val fallback = "モデルを取り込めませんでした"
        assertEquals("モデルのサイズが一致しません", ModelPolicy.sanitizeErrorMessage("モデルのサイズが一致しません", fallback))
        for (leaky in listOf(
            "Failed to fetch https://huggingface.co/StudioYebisu-ship-it/model",
            "Redirect blocked: http://evil.example/model",
            "Cannot open content://com.android.externalstorage.documents/document/primary:alice",
            "Cannot open /storage/emulated/0/Download/haas.safetensors",
            "Cannot open /data/user/0/com.studioyebisu.haasandroid/files/model",
            "Owner alice@example.com denied",
            "line1\nline2",
            "山田太郎のファイル",
            "",
            null,
        )) {
            assertEquals(fallback, ModelPolicy.sanitizeErrorMessage(leaky, fallback))
        }
    }
}
