package com.studioyebisu.haasandroid

import com.studioyebisu.haasandroid.ModelVariant.V10_TERNARY
import com.studioyebisu.haasandroid.ModelVariant.V15_Q4
import com.studioyebisu.haasandroid.ModelVariant.V15_TERNARY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelVariantTest {
    @Test fun homeOffersV15TernaryAndFourBitWithSizeAndAccuracy() {
        assertEquals(listOf(V15_TERNARY, V15_Q4), ModelVariant.downloads)
        assertEquals("168.05 MiB · 文字誤り率 4.97%", V15_TERNARY.facts)
        assertEquals("322.85 MiB · 文字誤り率 4.06%", V15_Q4.facts)
        assertFalse(V10_TERNARY.offered)
    }

    @Test fun everyModelKeepsItsOwnFileSoInstallingOneNeverReplacesAnother() {
        val variants = ModelVariant.entries
        assertEquals(variants.size, variants.map { it.filename }.toSet().size)
        assertEquals(variants.size, variants.map { it.id }.toSet().size)
        assertEquals("haas-ja-ternary.safetensors", V10_TERNARY.filename)
        for (variant in variants) {
            assertEquals(variant, ModelVariant.fromId(variant.id))
            assertEquals(variant, ModelVariant.ofSize(variant.bytes))
            assertTrue(variant.name, Regex("^[0-9a-f]{64}$").matches(variant.sha256))
        }
        assertNull(ModelVariant.ofSize(null))
        assertNull(ModelVariant.ofSize(3L))
    }

    @Test fun startupLoadsOnlyAModelThatAlreadyLoadedOnThisDevice() {
        assertEquals(V15_Q4, HaasEngine.activeVariant("v1.5-q4") { true })
        assertEquals(V10_TERNARY, HaasEngine.activeVariant(null) { it == V10_TERNARY })
        assertEquals(V10_TERNARY, HaasEngine.activeVariant("removed-id") { it == V10_TERNARY })
        assertNull(HaasEngine.activeVariant(null) { it != V10_TERNARY })
    }
}
