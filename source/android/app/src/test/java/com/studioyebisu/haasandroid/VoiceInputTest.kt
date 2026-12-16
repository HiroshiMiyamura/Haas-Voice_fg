package com.studioyebisu.haasandroid

import android.text.InputType
import com.studioyebisu.haasandroid.MicPress.Action
import org.junit.Assert.*
import org.junit.Test

class VoiceInputTest {
    private fun press() = MicPress(10f, 60f).apply { down() }

    @Test fun onlyACompletedDragCircleOpensTheDictionary() {
        val mic = press()
        fun circle() {
            for (i in 1..36) {
                val angle = Math.PI * i / 18
                mic.move(42f * (kotlin.math.cos(angle).toFloat() - 1f), 42f * kotlin.math.sin(angle).toFloat())
            }
        }
        circle()
        assertEquals(Action.NONE, mic.hold())
        assertEquals(Action.ADD_WORD, mic.up(640, false))
        assertEquals(Action.NONE, mic.up(650, false))
        mic.down()
        circle()
        assertEquals(Action.DOCK, mic.up(640, true))
        mic.down()
        assertEquals(Action.START_HOLD, mic.hold())
        circle()
        assertEquals(Action.COMMIT, mic.up(1100, false))
        mic.down()
        mic.move(90f, 0f)
        assertEquals(Action.DOCK, mic.up(300, false))
    }

    @Test fun tapKeepsTheMicOpenOnlyUntilSecondTap() {
        val mic = press()
        assertEquals(Action.NONE, mic.move(3f, 4f))
        assertEquals(Action.HANDS_FREE, mic.up(72, false))
        assertEquals(Action.NONE, mic.hold())
        assertEquals(Action.NONE, mic.up(900, false))
    }

    @Test fun liftingAfterHoldCommitsOnce() {
        val mic = press()
        assertEquals(Action.START_HOLD, mic.hold())
        assertEquals(Action.NONE, mic.hold())
        assertEquals(Action.NONE, mic.move(5f, -3f))
        assertEquals(Action.COMMIT, mic.up(800, false))
        assertEquals(Action.NONE, mic.up(1000, false))
    }

    @Test fun eitherCancelledGestureDropsSpeech() {
        assertEquals(Action.CANCEL, press().up(10, true))
        assertEquals(Action.CANCEL, press().up(1500, true))
        val mic = press()
        assertEquals(Action.START_HOLD, mic.hold())
        assertEquals(Action.CANCEL_HINT, mic.move(-3f, -120f))
        assertEquals(Action.CANCEL, mic.up(700, false))
    }

    @Test fun slidingBackBeforeReleasingRestoresCommit() {
        val mic = press()
        mic.hold()
        mic.move(-5f, -110f)
        assertEquals(Action.RECORD_HINT, mic.move(-10f, -18f))
        assertEquals(Action.COMMIT, mic.up(902, false))
    }

    @Test fun draggingWhileIdleCannotTurnIntoDictation() {
        val mic = press()
        assertEquals(Action.DRAG, mic.move(-40f, -3f))
        assertEquals(Action.NONE, mic.hold())
        assertEquals(Action.DRAG, mic.move(-240f, -200f))
        assertEquals(Action.DOCK, mic.up(1100, false))
        assertFalse(mic.tracking)
        assertEquals(Action.NONE, mic.hold())
    }

    @Test fun diagonalDragAndQuickReturnNeverStartTheMic() {
        val mic = press()
        assertEquals(Action.DRAG, mic.move(-8f, 8f))
        assertEquals(Action.DRAG, mic.move(0f, 0f))
        assertEquals(Action.DOCK, mic.up(200, false))
        assertEquals(Action.NONE, mic.hold())
        mic.down()
        assertEquals(Action.HANDS_FREE, mic.up(120, false))
    }

    @Test fun interruptedPressOrLateTimerCannotOpenTheMicAfterRelease() {
        val mic = press()
        assertEquals(Action.CANCEL, mic.up(128, true))
        assertEquals(Action.NONE, mic.hold())
        mic.down()
        assertEquals(Action.NONE, mic.up(MicPress.HOLD_MS + 90, false))
        assertEquals(Action.NONE, mic.hold())
    }

    @Test fun preservesTextOnBothSidesOfTheCursor() {
        assertEquals(EditorState("前音声後", 3, 3), EditorState("前後", 1, 1).replaced("音声"))
        assertEquals(EditorState("前音声後", 3, 3), EditorState("前古い後", 1, 3).replaced("音声"))
        assertEquals(EditorState("前音声後", 3, 3), EditorState("前古い後", 3, 1).replaced("音声"))
    }

    @Test fun invalidRangesNeverTriggerAnAppendOrSplitAnEmoji() {
        assertNull(EditorState("猫", -1, -1).replaced("音声"))
        assertNull(EditorState("猫", 1, 2).replaced("音声"))
        assertNull(EditorState("🍊", 1, 1).replaced("りんご"))
        assertEquals(EditorState("🍊だよ", 4, 4), EditorState("🍊", 2, 2).replaced("だよ"))
    }

    @Test fun protectsPasswordsRegardlessOfInputFlags() {
        for (variation in intArrayOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )) assertTrue(privateField(InputType.TYPE_CLASS_TEXT or variation or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        assertTrue(privateField(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(privateField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))
        assertFalse(privateField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
    }

    @Test fun longestTermWinsWithoutRegexOrSecondPass() {
        val words = mapOf("東京" to "京都", "東京駅" to "新宿", "新宿" to "品川", "a.b" to "$1")
        assertEquals("新宿で京都。a*b$1", VoiceText.format("東京駅で東京。a*ba.b", words, false))
    }

    @Test fun periodPreferencePreservesInternalStopsAndQuestions() {
        assertEquals("はい。次です", VoiceText.format(" はい。次です。 ", emptyMap(), true))
        assertEquals("本当？", VoiceText.format("本当？", emptyMap(), true))
        assertEquals("了解。", VoiceText.format("了解。", emptyMap(), false))
    }
}
