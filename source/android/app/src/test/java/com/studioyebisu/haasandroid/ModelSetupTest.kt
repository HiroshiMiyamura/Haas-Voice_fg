package com.studioyebisu.haasandroid

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ModelSetupTest {
    @Test fun progressAndCompletionFollowTheNewActivityWithoutDuplicatingTheDownload() {
        val workers = mutableListOf<() -> Unit>()
        val main = mutableListOf<() -> Unit>()
        val setup = ModelSetup({ workers.add(it) }, { main.add(it) })
        val delivered = mutableListOf<ModelSetup.Status>()
        val first: () -> Unit = { delivered.add(setup.status) }
        setup.attach(first)
        assertTrue(setup.start("取得中") { progress -> progress(61); null })
        workers.single()()
        main[0]()
        setup.detach(first)
        assertFalse(setup.start("取得中") { fail("duplicate"); null })
        val fresh = mutableListOf<ModelSetup.Status>()
        setup.attach { fresh.add(setup.status) }
        assertEquals(ModelSetup.Status(true, "取得中", 61), fresh.single())
        main[1]()
        assertFalse(fresh.last().busy)
        assertTrue(delivered.last().busy)
        assertEquals(1, workers.size)
    }

    @Test fun retryIsAvailableAfterFailureWithoutAnyActivity() {
        val setup = ModelSetup({ it() }, { it() })
        setup.start("取得中") { throw IllegalStateException("モデルのサイズが一致しません") }
        assertEquals(ModelSetup.Status(label = "モデルのサイズが一致しません"), setup.status)
        assertTrue(setup.start("取得中") { null })
        assertEquals(ModelSetup.Status(), setup.status)
    }

    @Test fun hidesUrlsAndRawExceptionsAndAllowsReselectionAfterCancel() {
        val setup = ModelSetup({ it() }, { it() })
        setup.start("取得中") { throw IllegalStateException("https://evil.example/secret?user=alice@example.com") }
        assertEquals(ModelSetup.Status(label = "モデルを取り込めませんでした"), setup.status)
        assertFalse(setup.status.busy)

        assertTrue(setup.start("取得中") { throw RuntimeException("/storage/emulated/0/Download/private.bin") })
        assertEquals(ModelSetup.Status(label = "モデルを取り込めませんでした"), setup.status)

        assertTrue(setup.start("取得中") { throw CancellationException("cancelled") })
        assertEquals(ModelSetup.Status(label = "モデルの取り込みをキャンセルしました"), setup.status)
        assertTrue(setup.start("取得中") { null })
        assertEquals(ModelSetup.Status(), setup.status)
    }
}
