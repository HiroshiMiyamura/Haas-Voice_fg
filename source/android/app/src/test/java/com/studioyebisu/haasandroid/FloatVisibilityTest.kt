package com.studioyebisu.haasandroid

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatVisibilityTest {
    private fun shown(
        keyboard: Boolean = true,
        editor: Boolean? = true,
        restricted: Boolean = false,
        unlocked: Boolean = true,
        ownIme: Boolean = false,
        only: Boolean = true,
    ) = showFloatingMic(only, keyboard, editor, restricted, unlocked, ownIme)

    @Test fun manualCopyStillFollowsTheKeyboardWithoutAccessibility() {
        assertFalse(shown(keyboard = false, editor = null))
        assertTrue(shown(editor = null))
        assertFalse(shown(editor = null, restricted = true))
    }

    @Test fun legacyInsetsIgnoreSystemBarsAndTransientEmptyFrames() {
        for (bottom in listOf(0, -1, 2100, 2200, 2400, 2500)) {
            assertEquals(0, legacyKeyboardInset(2400, bottom, 300))
        }
        assertEquals(916, legacyKeyboardInset(2400, 1484, 300))
    }

    @Test fun dismissingTheKeyboardHidesTheMicEvenIfTheFieldRetainsFocus() {
        assertFalse(shown(keyboard = false))
        assertTrue(shown())
        assertFalse(shown(editor = false))
    }

    @Test fun onlyExplicitAlwaysModeStaysVisibleOnTheHomeScreen() {
        assertTrue(shown(keyboard = false, editor = false, only = false))
        assertTrue(shown(keyboard = false, editor = null, only = false))
    }

    @Test fun lockRestrictedFieldsAndVoiceKeyboardOverrideBothModes() {
        for (only in listOf(false, true)) {
            assertFalse(shown(only = only, restricted = true))
            assertFalse(shown(only = only, unlocked = false))
            assertFalse(shown(only = only, ownIme = true))
        }
    }
}
