package com.studioyebisu.haasandroid

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test

class DirectEditorTest {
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
