package com.studioyebisu.haasandroid

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaasImeEditorTest {
    @Test
    fun passwordNumericUriAndPrivateFieldsRejectDictation() {
        for (variation in intArrayOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        )) {
            assertFalse(allowsImeDictation(InputType.TYPE_CLASS_TEXT or variation, 0))
        }
        assertFalse(allowsImeDictation(InputType.TYPE_NULL, 0))
        assertFalse(allowsImeDictation(InputType.TYPE_CLASS_NUMBER, 0))
        assertFalse(allowsImeDictation(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, 0))
        assertFalse(allowsImeDictation(InputType.TYPE_CLASS_PHONE, 0))
        assertFalse(
            allowsImeDictation(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING),
        )
    }

    @Test
    fun messageFieldAcceptsDictationEvenWhenHostAdvertisesSendAction() {
        val inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
        assertTrue(allowsImeDictation(inputType, EditorInfo.IME_ACTION_SEND))
    }

    @Test
    fun undoExpectsOnlyTheNewVoiceTextAtTheOriginalSelection() {
        val before = checkNotNull(ImeEditorSnapshot.fromText("前置換後", 5, 3, 1))
        val voice = "音声🎙"
        val expected = before.afterCommit(voice)
        val current = ImeEditorSnapshot.fromText("前${voice}後", 5, 1 + voice.length, 1 + voice.length)

        assertEquals(6, before.start)
        assertEquals("置換", before.selected)
        assertEquals(current, expected)
        assertNotEquals(expected, ImeEditorSnapshot.fromText("前${voice}後", 6, 1 + voice.length, 1 + voice.length))
        assertNotEquals(expected, ImeEditorSnapshot.fromText("別${voice}後", 5, 1 + voice.length, 1 + voice.length))
        assertNotEquals(expected, ImeEditorSnapshot.fromText("前文字🎙後", 5, 1 + voice.length, 1 + voice.length))
        assertNotEquals(expected, ImeEditorSnapshot.fromText("前${voice}後", 5, 1, 1 + voice.length))
    }

    @Test
    fun missingEditorOffsetsAndInvalidSelectionsCannotAuthorizeChanges() {
        assertNull(ImeEditorSnapshot.fromText("本文", -1, 1, 1))
        assertNull(ImeEditorSnapshot.fromText("本文", 0, -1, 1))
        assertNull(ImeEditorSnapshot.fromText("本文", 0, 1, 3))
        assertNull(ImeEditorSnapshot.fromText("🎙", 0, 1, 1))
    }

    @Test
    fun boundedPartsSnapshotMatchesSelectionAndTrimsWithoutFullText() {
        val snapshot = checkNotNull(
            ImeEditorSnapshot.fromBoundedParts(
                selectionStart = 3,
                selectionEnd = 1,
                before = "前",
                selected = "置換",
                after = "後",
            ),
        )
        assertEquals(ImeEditorSnapshot(1, 3, "前", "置換", "後"), snapshot)

        val longBefore = "a".repeat(40)
        val longAfter = "b".repeat(40)
        val trimmed = checkNotNull(
            ImeEditorSnapshot.fromBoundedParts(
                selectionStart = 40,
                selectionEnd = 40,
                before = longBefore,
                selected = null,
                after = longAfter,
            ),
        )
        assertEquals(ImeEditorSnapshot.CONTEXT_LENGTH, trimmed.before.length)
        assertEquals(ImeEditorSnapshot.CONTEXT_LENGTH, trimmed.after.length)
        assertEquals("", trimmed.selected)
    }

    @Test
    fun boundedPartsRejectsMismatchedOffsetsMissingSelectionAndSplitSurrogates() {
        assertNull(ImeEditorSnapshot.fromBoundedParts(-1, -1, "", null, ""))
        assertNull(ImeEditorSnapshot.fromBoundedParts(5, 5, "abc", null, ""))
        assertNull(ImeEditorSnapshot.fromBoundedParts(1, 3, "前", null, "後"))
        assertNull(ImeEditorSnapshot.fromBoundedParts(1, 3, "前", "短", "後"))
        assertNull(ImeEditorSnapshot.fromBoundedParts(1, 1, "\uD83C", null, "\uDF99"))
        assertNull(ImeEditorSnapshot.fromBoundedParts(1, 3, "\uD83C", "\uDF99あ", ""))
        assertNull(ImeEditorSnapshot.fromBoundedParts(0, 2, "", "あ\uD83C", "\uDF99"))
    }

    @Test
    fun undoDoesNotKeepLongDictationsOrStaleEditorText() {
        val state = ImeDictationState<String>()
        state.onStartInputView(0, 0, interactive = true, locked = false) {}
        val target = checkNotNull(state.createTarget("note", InputType.TYPE_CLASS_TEXT, 0))
        val empty = checkNotNull(ImeEditorSnapshot.fromText("", 0, 0, 0))
        state.recordUndo(target, empty, "声".repeat(512))
        assertTrue(state.hasRetainedText)
        state.recordUndo(target, empty, "声".repeat(513))
        assertFalse(state.hasRetainedText)
        state.onLeaveInput {}
        state.recordUndo(target, empty, "古い結果")
        assertFalse(state.hasRetainedText)
    }

    @Test
    fun normalDictationLongPressSelectionReplaceAndUndoWorkOnNormalField() {
        val state = ImeDictationState<String>()
        val editor = "note-editor"
        var cancels = 0

        state.onStartInputView(1, 3, interactive = true, locked = false) { cancels++ }
        val target = checkNotNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
        val recording = checkNotNull(
            state.startDictation(target, sameEditor = true) { true },
        )
        state.setPress(pointerId = 0, dictation = recording, wasRecording = false)

        val anchor = checkNotNull(ImeEditorSnapshot.fromText("前置換後", 0, 1, 3))
        assertTrue(state.captureAnchor(recording, sameEditor = true, readSnapshot = { anchor }) { cancels++ })
        assertTrue(state.markProcessing())

        assertEquals(
            ImeCommitAction.Deferred,
            state.beginCommit("音声", sameEditor = true) { cancels++ },
        )
        assertEquals("音声", recording.pendingText)

        val released = checkNotNull(state.clearPress())
        assertEquals(recording, released.dictation)
        val ready = state.beginCommit(checkNotNull(recording.pendingText), sameEditor = true) { cancels++ }
        assertEquals(ImeCommitAction.Ready(target, anchor, "音声"), ready)

        state.recordUndo(target, anchor, "音声")
        assertTrue(state.hasRetainedText)
        assertEquals(3, state.selectionStart)
        assertEquals(3, state.selectionEnd)

        val undo = checkNotNull(state.takeUndo { cancels++ })
        assertEquals(anchor, undo.before)
        assertEquals(anchor.afterCommit("音声"), undo.expected)
        assertFalse(state.hasRetainedText)
        assertEquals(0, cancels)
    }

    @Test
    fun sensitiveFieldBlocksTargetCreationAndRetainsNoText() {
        val state = ImeDictationState<String>()
        state.onStartInputView(0, 0, interactive = true, locked = false) {}

        assertNull(
            state.createTarget(
                "pw-editor",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                0,
            ),
        )
        assertNull(
            state.createTarget(
                "incognito-editor",
                InputType.TYPE_CLASS_TEXT,
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
            ),
        )
        assertFalse(state.hasRetainedText)
    }

    @Test
    fun switchingTargetCancelsRecordingInferenceAndClearsRetainedText() {
        val state = ImeDictationState<String>()
        val editor = "reused-editor"
        var cancels = 0

        state.onStartInputView(0, 0, interactive = true, locked = false) { cancels++ }
        val firstTarget = checkNotNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
        val anchor = checkNotNull(ImeEditorSnapshot.fromText("前後", 0, 1, 1))
        state.recordUndo(firstTarget, anchor, "音声")
        val recording = checkNotNull(state.startDictation(firstTarget, sameEditor = true) { true })
        state.setPress(0, recording, false)
        assertTrue(state.captureAnchor(recording, sameEditor = true, readSnapshot = { anchor }) { cancels++ })
        assertEquals(ImeCommitAction.Deferred, state.beginCommit("途中", sameEditor = true) { cancels++ })
        assertTrue(state.hasRetainedText)

        state.onStartInput(0, 0) { cancels++ }
        assertEquals(1, cancels)
        assertNull(state.active)
        assertNull(state.undo)
        assertNull(state.press)
        assertFalse(state.hasRetainedText)

        state.onStartInputView(0, 0, interactive = true, locked = false) { cancels++ }
        assertFalse(state.isCurrent(firstTarget, sameEditor = true))
        assertEquals(ImeCommitAction.Ignore, state.beginCommit("遅延", sameEditor = true) { cancels++ })
    }

    @Test
    fun screenOffCancelsActiveDictationClearsUndoAndBlocksNewDictation() {
        val state = ImeDictationState<String>()
        val editor = "note-editor"
        var cancels = 0

        state.onStartInputView(1, 1, interactive = true, locked = false) { cancels++ }
        val target = checkNotNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
        val anchor = checkNotNull(ImeEditorSnapshot.fromText("前後", 0, 1, 1))
        state.recordUndo(target, anchor, "前回")
        val recording = checkNotNull(state.startDictation(target, sameEditor = true) { true })
        assertTrue(state.captureAnchor(recording, sameEditor = true, readSnapshot = { anchor }) { cancels++ })
        assertTrue(state.markProcessing())

        state.onScreenOff { cancels++ }

        assertEquals(1, cancels)
        assertFalse(state.isVisible)
        assertNull(state.active)
        assertNull(state.undo)
        assertFalse(state.hasRetainedText)
        assertNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
        assertFalse(state.isCurrent(target, sameEditor = true))
        assertEquals(ImeCommitAction.Ignore, state.beginCommit("結果", sameEditor = true) { cancels++ })
    }

    @Test
    fun deviceLockClearsStateAndUnlockDoesNotRestorePriorTargetOrUndo() {
        val state = ImeDictationState<String>()
        val editor = "note-editor"
        var cancels = 0

        state.onStartInputView(0, 0, interactive = true, locked = true) { cancels++ }
        assertFalse(state.isVisible)
        assertNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))

        state.onDeviceStateChanged(interactive = true, locked = false) { cancels++ }
        assertTrue(state.isVisible)
        val target = checkNotNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
        val anchor = checkNotNull(ImeEditorSnapshot.fromText("前後", 0, 1, 1))
        state.recordUndo(target, anchor, "音声")
        val recording = checkNotNull(state.startDictation(target, sameEditor = true) { true })
        assertTrue(state.captureAnchor(recording, sameEditor = true, readSnapshot = { anchor }) { cancels++ })

        state.onDeviceStateChanged(interactive = true, locked = true) { cancels++ }
        assertEquals(1, cancels)
        assertFalse(state.isVisible)
        assertFalse(state.hasRetainedText)
        assertNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))

        state.onDeviceStateChanged(interactive = true, locked = false) { cancels++ }
        assertTrue(state.isVisible)
        assertFalse(state.hasRetainedText)
        assertFalse(state.isCurrent(target, sameEditor = true))
    }

    @Test
    fun windowHiddenOrLeavingInputCancelsDictationAndBlocksLateAnchorOrCommit() {
        val state = ImeDictationState<String>()
        val editor = "note-editor"
        var cancels = 0

        state.onStartInputView(1, 1, interactive = true, locked = false) { cancels++ }
        val target = checkNotNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
        val recording = checkNotNull(state.startDictation(target, sameEditor = true) { true })
        var snapshotCalls = 0
        assertFalse(
            state.captureAnchor(
                recording,
                sameEditor = true,
                inputViewShown = false,
                readSnapshot = {
                    snapshotCalls++
                    ImeEditorSnapshot.fromText("前後", 0, 1, 1)
                },
            ) { cancels++ },
        )
        assertEquals(0, snapshotCalls)
        assertEquals(1, cancels)
        assertFalse(state.hasRetainedText)

        val second = checkNotNull(state.startDictation(target, sameEditor = true) { true })
        val anchor = checkNotNull(ImeEditorSnapshot.fromText("前後", 0, 1, 1))
        assertTrue(state.captureAnchor(second, sameEditor = true, readSnapshot = { anchor }) { cancels++ })
        state.recordUndo(target, anchor, "音声")

        state.onLeaveInput { cancels++ }
        assertEquals(2, cancels)
        assertFalse(state.isVisible)
        assertFalse(state.hasRetainedText)
        assertNull(state.createTarget(editor, InputType.TYPE_CLASS_TEXT, 0))
    }
}
