package com.studioyebisu.haasandroid

import com.studioyebisu.haasandroid.HaasEngine.LoadResult
import com.studioyebisu.haasandroid.ModelVariant.V10_TERNARY
import com.studioyebisu.haasandroid.ModelVariant.V15_Q4
import com.studioyebisu.haasandroid.ModelVariant.V15_TERNARY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadedModelTest {
    private class FakeNative(private val keepsOldOnFailure: Boolean) {
        val loadable = mutableSetOf<ModelVariant>()
        val corrupted = mutableSetOf<ModelVariant>()
        var current: ModelVariant? = null
            private set

        fun load(variant: ModelVariant): LoadResult {
            if (variant in corrupted) return LoadResult(ok = false, error = HaasEngine.UNVERIFIED)
            if (variant in loadable) {
                current = variant
                return LoadResult(ok = true, modelName = variant.filename)
            }
            if (!keepsOldOnFailure) current = null
            return LoadResult(ok = false, error = HaasEngine.LOAD_FAILED)
        }
    }

    private fun loaded(native: FakeNative, variant: ModelVariant) = LoadedModel().also {
        native.loadable += variant
        assertTrue(it.switchTo(variant, native::load).ok)
    }

    @Test fun switchingUsesTheNewModelOnSuccess() {
        val native = FakeNative(keepsOldOnFailure = true)
        val slot = loaded(native, V15_TERNARY)
        native.loadable += V15_Q4

        assertTrue(slot.switchTo(V15_Q4, native::load).ok)
        assertEquals(V15_Q4, slot.variant)
        assertEquals(V15_Q4, native.current)
    }

    @Test fun nativeLoadFailureKeepsThePreviousModelWhetherOrNotNativeDroppedIt() {
        for (keepsOld in listOf(true, false)) {
            val native = FakeNative(keepsOld)
            val slot = loaded(native, V15_TERNARY)

            val result = slot.switchTo(V15_Q4, native::load)
            assertFalse(result.ok)
            assertEquals("keepsOld=$keepsOld", V15_TERNARY, slot.variant)
            assertEquals("keepsOld=$keepsOld", V15_TERNARY, native.current)
        }
    }

    @Test fun corruptedTargetNeverDisturbsTheLoadedModel() {
        val native = FakeNative(keepsOldOnFailure = false)
        val slot = loaded(native, V10_TERNARY)
        native.corrupted += V15_Q4

        assertEquals(HaasEngine.UNVERIFIED, slot.switchTo(V15_Q4, native::load).error)
        assertEquals(V10_TERNARY, slot.variant)
        assertEquals(V10_TERNARY, native.current)
    }

    @Test fun reportsNoModelWhenThePreviousOneCannotBeRestored() {
        val native = FakeNative(keepsOldOnFailure = false)
        val slot = loaded(native, V15_TERNARY)
        native.loadable.clear()

        assertFalse(slot.switchTo(V15_Q4, native::load).ok)
        assertNull(slot.variant)
        assertNull(native.current)
    }

    @Test fun firstLoadFailureLeavesNothingLoaded() {
        val native = FakeNative(keepsOldOnFailure = true)
        val slot = LoadedModel()

        assertFalse(slot.switchTo(V15_Q4, native::load).ok)
        assertNull(slot.variant)
    }

    @Test fun failureMessageNamesTheModelStillInUse() {
        val kept = ModelSetup.failure(V15_Q4, HaasEngine.LOAD_FAILED, V15_TERNARY)
        assertTrue(kept, kept.contains(V15_Q4.title) && kept.contains(V15_TERNARY.title))
        val refetch = ModelSetup.failure(V15_Q4, HaasEngine.UNVERIFIED, null)
        assertTrue(refetch, refetch.contains("再取得"))
        assertFalse(refetch, refetch.contains(V15_TERNARY.title))
    }
}
