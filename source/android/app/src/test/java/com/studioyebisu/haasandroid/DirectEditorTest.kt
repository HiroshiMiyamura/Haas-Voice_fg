package com.studioyebisu.haasandroid

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test

class DirectEditorTest {
    private val appPackage = "com.studioyebisu.haasandroid"
    private val trialPackage = "com.studioyebisu.haasandroid.trial"
    private val serviceClass = "com.studioyebisu.haasandroid.HaasAccessibilityService"

    @Test fun systemPermissionAndLegacyToggleCannotReplaceDisclosureConsent() {
        assertFalse(directAllowed(consent = false, enabled = true))
        assertFalse(directAllowed(consent = false, enabled = false))
        assertFalse(directAllowed(consent = true, enabled = false))
        assertTrue(directAllowed(consent = true, enabled = true))
    }

    @Test fun enabledServicesListMatchesOnlyThisPackageAndService() {
        assertFalse(isAccessibilityServiceListed(null, appPackage, serviceClass))
        assertFalse(isAccessibilityServiceListed("", appPackage, serviceClass))
        assertFalse(isAccessibilityServiceListed("malformed:com.other.app", appPackage, serviceClass))
        assertFalse(
            isAccessibilityServiceListed(
                "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService",
                appPackage,
                serviceClass,
            ),
        )
        assertTrue(
            isAccessibilityServiceListed(
                "com.other/com.other.Svc:$appPackage/$serviceClass",
                appPackage,
                serviceClass,
            ),
        )
        assertTrue(
            isAccessibilityServiceListed(
                "$appPackage/.HaasAccessibilityService",
                appPackage,
                serviceClass,
            ),
        )
        val trialOnly = "$trialPackage/$serviceClass"
        assertTrue(isAccessibilityServiceListed(trialOnly, trialPackage, serviceClass))
        assertFalse(isAccessibilityServiceListed(trialOnly, appPackage, serviceClass))
        assertFalse(isAccessibilityServiceListed("$appPackage/.HaasAccessibilityService", trialPackage, serviceClass))
    }

    @Test fun inAppPausePreservesOsPermissionSignalWhileOsOffClearsIt() {
        val off = directAccessMode(serviceConnected = false, settingEnabled = false, consent = true, inAppEnabled = true)
        assertEquals(DirectAccessMode.OS_OFF, off)
        assertFalse(off.osPermissionEnabled)
        assertFalse(off.switchChecked)
        assertFalse(off.canDisableInApp)

        val paused = directAccessMode(serviceConnected = true, settingEnabled = true, consent = true, inAppEnabled = false)
        assertEquals(DirectAccessMode.PAUSED_OS_ON, paused)
        assertTrue(paused.osPermissionEnabled)
        assertFalse(paused.switchChecked)
        assertTrue(paused.canDisableInApp)
        assertNotEquals(off.statusText(floatRunning = true), paused.statusText(floatRunning = true))
        assertTrue(paused.statusText(floatRunning = false).contains("OSのユーザー補助はオンのまま"))
        assertTrue(off.statusText(floatRunning = false).contains("ユーザー補助オフ"))
        assertNotEquals(off.heroHint(), paused.heroHint())

        val needsConsent = directAccessMode(serviceConnected = true, settingEnabled = false, consent = false, inAppEnabled = true)
        assertEquals(DirectAccessMode.NEEDS_CONSENT_OS_ON, needsConsent)
        assertTrue(needsConsent.osPermissionEnabled)
        assertFalse(needsConsent.switchChecked)
        assertTrue(needsConsent.canDisableInApp)

        val unbound = directAccessMode(serviceConnected = false, settingEnabled = true, consent = true, inAppEnabled = true)
        assertEquals(DirectAccessMode.UNBOUND_OS_ON, unbound)
        assertTrue(unbound.osPermissionEnabled)
        assertFalse(unbound.switchChecked)
        assertFalse(unbound.canDisableInApp)

        val active = directAccessMode(serviceConnected = true, settingEnabled = true, consent = true, inAppEnabled = true)
        assertEquals(DirectAccessMode.ACTIVE, active)
        assertTrue(active.osPermissionEnabled)
        assertTrue(active.switchChecked)
        assertTrue(active.canDisableInApp)
        assertNull(active.heroHint())
    }

    @Test fun disableActionPrefersSelfDisableAndFallsBackToHaasSettings() {
        var calls = 0
        assertEquals(
            DirectDisableAction.ALREADY_OFF,
            resolveDisableAction(DirectAccessMode.OS_OFF) { calls++; true },
        )
        assertEquals(0, calls)

        for (mode in listOf(DirectAccessMode.ACTIVE, DirectAccessMode.PAUSED_OS_ON, DirectAccessMode.NEEDS_CONSENT_OS_ON)) {
            assertEquals(DirectDisableAction.DISABLE_SELF, resolveDisableAction(mode) { calls++; true })
            assertEquals(DirectDisableAction.OPEN_HAAS_SETTINGS, resolveDisableAction(mode) { calls++; false })
        }
        assertEquals(6, calls)

        assertEquals(
            DirectDisableAction.OPEN_HAAS_SETTINGS,
            resolveDisableAction(DirectAccessMode.UNBOUND_OS_ON) { calls++; true },
        )
        assertEquals(6, calls)
    }

    @Test fun directAndImeDialogsOfferHaasOnlyDisableImeFallbackAndMakeNoPlayGuarantee() {
        val offSpec = directDialogSpec(DirectAccessMode.OS_OFF)
        assertEquals(DirectDialogAction.CONSENT_AND_ENABLE, offSpec.positive.action)
        assertEquals(DirectDialogAction.OPEN_APP_DETAILS, offSpec.neutral.action)
        assertEquals(DirectDialogAction.DECLINE_CONSENT, offSpec.negative.action)

        val consentSpec = directDialogSpec(DirectAccessMode.NEEDS_CONSENT_OS_ON)
        assertEquals(DirectDialogAction.CONSENT_AND_ENABLE, consentSpec.positive.action)
        assertEquals(DirectDialogAction.DISABLE_HAAS_ACCESSIBILITY, consentSpec.neutral.action)
        assertEquals(DirectDialogAction.DECLINE_CONSENT, consentSpec.negative.action)

        for (mode in listOf(DirectAccessMode.ACTIVE, DirectAccessMode.PAUSED_OS_ON, DirectAccessMode.UNBOUND_OS_ON)) {
            val spec = directDialogSpec(mode)
            assertEquals(DirectDialogAction.DISABLE_HAAS_ACCESSIBILITY, spec.positive.action)
            assertEquals(DirectDialogAction.OPEN_HAAS_OS_SETTINGS, spec.neutral.action)
            assertEquals(DirectDialogAction.CLOSE, spec.negative.action)
        }

        for (mode in DirectAccessMode.entries) {
            val message = directDialogSpec(mode).message
            assertTrue(message.contains("音声キーボード"))
            assertTrue(message.contains("配布元にかかわらず"))
            assertFalse(message.contains("Play版なら使え"))
            assertFalse(message.contains("Google Playから入れれば解消"))
        }

        val imeDisabled = imeGuideDialogSpec(imeEnabled = false)
        assertEquals(ImeDialogAction.OPEN_IME_SETTINGS, imeDisabled.positive.action)
        assertNull(imeDisabled.neutral)
        assertEquals(ImeDialogAction.CLOSE, imeDisabled.negative.action)
        assertTrue(imeDisabled.message.contains("ユーザー補助をオフにしたまま"))

        val imeReady = imeGuideDialogSpec(imeEnabled = true)
        assertEquals(ImeDialogAction.SHOW_IME_PICKER, imeReady.positive.action)
        assertEquals(ImeDialogAction.OPEN_IME_SETTINGS, imeReady.neutral?.action)
        assertEquals(ImeDialogAction.CLOSE, imeReady.negative.action)
    }

    @Test fun copyOnlyDropsOldTargetAndBlocksPasswords() {
        val field = editor(0)
        val old = field.stamp
        field.copyOnly(normal, 0)
        assertNotEquals(old, field.stamp)
        field.selection(0, 0, -1, -1)
        assertFalse(field.editing)
        assertFalse(field.restricted)
        assertFalse(field.canRead())
        assertNull(field.snapshot("memo", 0, 0, 0))
        field.copyOnly(normal or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0)
        assertTrue(field.restricted)
        assertFalse(field.canRead())
    }

    private val normal = InputType.TYPE_CLASS_TEXT
    private fun editor(start: Int, end: Int = start) = DirectEditor().apply {
        focus("memo.app", normal, 0, start, end)
    }

    @Test fun movingAwayAndBackInvalidatesPendingWrites() {
        val d = editor(2)
        val first = d.stamp
        d.selection(3, 3, -1, -1)
        d.selection(2, 2, -1, -1)
        assertNotEquals(first, d.stamp)
        assertEquals(first.session, d.stamp.session)
        val second = d.stamp
        d.focus("memo.app", normal, 0, 2, 2)
        assertNotEquals(second.session, d.stamp.session)
        assertFalse(d.accepts("another.app", normal, 0))
        d.clear()
        assertFalse(d.canRead())
    }

    @Test fun sensitiveOrUnknownTargetsCannotBeRead() {
        val d = editor(0)
        for (input in listOf(InputType.TYPE_NULL, InputType.TYPE_CLASS_NUMBER,
            normal or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            normal or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            normal or InputType.TYPE_TEXT_VARIATION_PASSWORD)) {
            d.focus("memo.app", input, 0, 0, 0)
            assertTrue(d.restricted)
            assertFalse(d.canRead())
            assertNull(d.snapshot("abc", 0, 0, 0))
        }
        d.focus("memo.app", normal, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, 0, 0)
        assertTrue(d.restricted)
        d.focus(null, normal, 0, 0, 0)
        assertFalse(d.canRead())
        assertFalse(editor(-1).canRead())
        assertFalse(editor(513, 0).canRead())
        assertTrue(editor(512, 0).canRead())
    }

    @Test fun composingTextIsNeverOverwritten() {
        val d = editor(2)
        val initial = d.stamp
        d.selection(2, 2, 0, 2)
        assertFalse(d.canRead())
        d.selection(2, 2, -1, -1)
        assertTrue(d.canRead())
        assertNotEquals(initial, d.stamp)
    }

    @Test fun offsetsReversedSelectionsAndSurrogatesAreChecked() {
        val d = editor(103, 101)
        val before = ImeEditorSnapshot(101, 103, "前", "古い", "後")
        assertEquals(before, d.snapshot("前古い後", 100, 3, 1))
        assertEquals(before, d.snapshot("前古い後", -1, 1, 3))
        assertNull(d.snapshot("前古い後", 101, 1, 3))
        assertNull(d.snapshot("前古い後", Int.MAX_VALUE, 1, 3))
        assertNull(d.snapshot("前古い後", -1, 1, 1))
        assertNull(editor(1).snapshot("🍎", 0, 1, 1))
        assertEquals(ImeEditorSnapshot(102, 102, "前新", "", "後"), DirectEditor.afterCommit(before, "新"))
    }

    @Test fun longFieldsKeepOnlyTheirEditableContext() {
        val source = "あ".repeat(500) + "選択" + "い".repeat(600)
        val d = editor(500, 502)
        val snapshot = requireNotNull(d.snapshot(source, 0, 500, 502))
        assertEquals("あ".repeat(24), snapshot.before)
        assertEquals("い".repeat(24), snapshot.after)
        assertEquals("選択", snapshot.selected)
        val after = DirectEditor.afterCommit(snapshot, "う".repeat(301))
        assertEquals(801, after.start)
        assertEquals("う".repeat(24), after.before)
    }
}
