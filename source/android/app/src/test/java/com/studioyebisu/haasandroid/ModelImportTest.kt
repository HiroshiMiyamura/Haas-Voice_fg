package com.studioyebisu.haasandroid

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelImportTest {
    @get:Rule val files = TemporaryFolder()
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun cleanupOnlyTouchesInterruptedTemporaryModels() {
        val stale = files.newFile("haas123456.part")
        val kept = (ModelVariant.entries.map { it.filename } + listOf("haas-voice.part", "extra.part", "haas1.part.bak"))
            .map { files.newFile(it) }
        ModelImport.removeInterruptedDownloads(files.root)
        assertFalse(stale.exists())
        assertTrue(kept.all { it.exists() })
    }

    @Test fun replacesOnlyAfterHashAndSizeMatch() {
        val target = files.newFile("model")
        target.writeText("present")
        val events = mutableListOf<Int>()
        ModelImport.verifiedCopy("abc".byteInputStream(), target, 3, hash) {
            assertEquals("present", target.readText())
            events.add(it)
        }
        assertEquals(listOf(100), events)
        assertEquals("abc", target.readText())
        assertEquals(1, files.root.listFiles()!!.size)
    }

    @Test fun wrongLengthOrHashCannotOverwriteInstalledModel() {
        val target = files.newFile("model")
        target.writeText("good")
        for (bad in listOf("ab", "abcd", "abd", "bad")) {
            assertThrows(IllegalStateException::class.java) {
                ModelImport.verifiedCopy(bad.byteInputStream(), target, 3, hash) {}
            }
            assertEquals("good", target.readText())
            assertEquals(1, files.root.listFiles()!!.size)
        }
    }

    @Test fun cancellationPreservesInstalledModelAndCleansTempFile() {
        val target = files.newFile("model")
        target.writeText("good")
        assertThrows(CancellationException::class.java) {
            ModelImport.verifiedCopy("abc".byteInputStream(), target, 3, hash, isCancelled = { true }) {}
        }
        assertEquals("good", target.readText())
        assertEquals(1, files.root.listFiles()!!.size)
    }

    @Test fun nonProgressingStreamCannotStallOrReplaceAnExistingModel() {
        val target = files.newFile("model").apply { writeText("good") }
        val broken = object : InputStream() {
            private var calls = 0
            override fun read() = error("Unexpected single-byte read")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                check(++calls == 1)
                return 0
            }
        }
        assertThrows(IOException::class.java) {
            ModelImport.verifiedCopy(broken, target, 3, hash) {}
        }
        assertEquals("good", target.readText())
        assertEquals(1, files.root.listFiles()!!.size)
    }

    @Test fun ioFailureMidStreamPreservesInstalledModelAndCleansTempFile() {
        val target = files.newFile("model")
        target.writeText("good")
        val failing = object : InputStream() {
            private var emitted = false
            override fun read(): Int {
                if (!emitted) {
                    emitted = true
                    return 'a'.code
                }
                throw IOException("network dropped")
            }
        }
        assertThrows(IOException::class.java) {
            ModelImport.verifiedCopy(failing, target, 3, hash) {}
        }
        assertEquals("good", target.readText())
        assertEquals(1, files.root.listFiles()!!.size)
    }
}
