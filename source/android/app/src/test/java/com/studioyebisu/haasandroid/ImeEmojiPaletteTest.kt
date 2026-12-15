package com.studioyebisu.haasandroid

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeEmojiPaletteTest {
    @Test
    fun catalogProvidesJapaneseCategoriesAndValidUnicodeEmojis() {
        val categories = ImeEmojiCatalog.categories
        assertEquals(
            listOf(
                ImeEmojiCategoryId.FACES,
                ImeEmojiCategoryId.REACTIONS,
                ImeEmojiCategoryId.HEARTS,
                ImeEmojiCategoryId.SYMBOLS,
                ImeEmojiCategoryId.ANIMALS_FOOD,
            ),
            categories.map { it.id },
        )

        for (category in categories) {
            assertTrue(category.label.isNotBlank())
            assertTrue(category.items.isNotEmpty())
            val seen = mutableSetOf<String>()
            for (item in category.items) {
                assertTrue(item.text.isNotBlank())
                assertTrue(item.label.isNotBlank())
                assertTrue("Duplicate emoji ${item.text} in ${category.id}", seen.add(item.text))
                assertTrue("Malformed UTF-16 sequence in ${item.text}", hasBalancedSurrogates(item.text))
            }
        }
    }

    @Test
    fun catalogIncludesSkinToneAndZwjSequencesAndReplacesSelectionIntact() {
        val allEmojis = ImeEmojiCatalog.categories.flatMap { it.items }.map { it.text }
        val skinToneEmoji = "👍🏻"
        val zwjFamilyEmoji = "👨‍👩‍👧‍👦"

        assertTrue(skinToneEmoji in allEmojis)
        assertTrue(zwjFamilyEmoji in allEmojis)

        val selected = EditorState("前置換後", 1, 3)
        val afterFamily = checkNotNull(selected.replaced(zwjFamilyEmoji))
        assertEquals("前${zwjFamilyEmoji}後", afterFamily.text)
        assertEquals(1 + zwjFamilyEmoji.length, afterFamily.start)
        assertEquals(afterFamily.start, afterFamily.end)

        val afterSkinTone = checkNotNull(afterFamily.replaced(skinToneEmoji))
        assertEquals("前${zwjFamilyEmoji}${skinToneEmoji}後", afterSkinTone.text)
    }

    @Test
    fun paletteOpensClosesAndTogglesOnlyWhenEditingIsAllowed() {
        val palette = ImeEmojiPaletteState()
        assertFalse(palette.isOpen)
        assertEquals(ImeEmojiCategoryId.FACES, palette.selectedCategoryId)

        assertFalse(palette.toggle(canEdit = false))
        assertFalse(palette.isOpen)
        assertFalse(palette.open(canEdit = false))
        assertFalse(palette.isOpen)

        assertTrue(palette.toggle(canEdit = true))
        assertTrue(palette.isOpen)

        assertFalse(palette.toggle(canEdit = true))
        assertFalse(palette.isOpen)
        assertFalse(palette.close())
    }

    @Test
    fun paletteClosesAutomaticallyWhenEditingBecomesUnavailable() {
        val palette = ImeEmojiPaletteState()
        assertTrue(palette.open(canEdit = true))
        assertTrue(palette.canCommitEmoji(canEdit = true, emoji = "😀"))

        assertTrue(palette.syncAvailability(canEdit = false))
        assertFalse(palette.isOpen)
        assertFalse(palette.syncAvailability(canEdit = false))
        assertFalse(palette.canCommitEmoji(canEdit = false, emoji = "😀"))
    }

    @Test
    fun categorySelectionPersistsAcrossOpenClose() {
        val palette = ImeEmojiPaletteState()
        assertTrue(palette.open(canEdit = true))
        assertTrue(palette.selectCategory(ImeEmojiCategoryId.HEARTS))
        assertEquals(ImeEmojiCategoryId.HEARTS, palette.selectedCategory.id)
        assertFalse(palette.selectCategory(ImeEmojiCategoryId.HEARTS))

        assertTrue(palette.close())
        assertTrue(palette.open(canEdit = true))
        assertEquals(ImeEmojiCategoryId.HEARTS, palette.selectedCategoryId)
    }

    @Test
    fun continuousEmojiCommitsKeepPaletteOpenAndRejectEmptyOrClosedState() {
        val palette = ImeEmojiPaletteState()
        assertFalse(palette.canCommitEmoji(canEdit = true, emoji = "😀"))

        assertTrue(palette.open(canEdit = true))
        assertTrue(palette.canCommitEmoji(canEdit = true, emoji = "😀"))
        assertTrue(palette.canCommitEmoji(canEdit = true, emoji = "👨‍👩‍👧‍👦"))
        assertTrue(palette.isOpen)

        assertFalse(palette.canCommitEmoji(canEdit = true, emoji = ""))
        assertFalse(palette.canCommitEmoji(canEdit = false, emoji = "😀"))
    }

    @Test
    fun gridColumnsAdaptsToNarrowPortraitAndLandscapeWidths() {
        assertEquals(6, emojiGridColumns(availableWidthDp = 296))
        assertEquals(7, emojiGridColumns(availableWidthDp = 336))
        assertEquals(8, emojiGridColumns(availableWidthDp = 388))
        assertEquals(10, emojiGridColumns(availableWidthDp = 696))
        assertEquals(5, emojiGridColumns(availableWidthDp = 200))
        assertEquals(6, emojiGridColumns(availableWidthDp = 0))
    }

    @Test
    fun restrictedFieldsDictationAndLifecycleTransitionsClosePalette() {
        val dictation = ImeDictationState<String>()
        val palette = ImeEmojiPaletteState()

        dictation.onStartInputView(0, 0, interactive = true, locked = false) {}

        val passwordTarget = dictation.createTarget(
            "pw",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            0,
        )
        assertNull(passwordTarget)
        assertFalse(palette.open(canEdit = passwordTarget != null && dictation.active == null))

        val incognitoTarget = dictation.createTarget(
            "incognito",
            InputType.TYPE_CLASS_TEXT,
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
        )
        assertNull(incognitoTarget)
        assertFalse(palette.open(canEdit = incognitoTarget != null && dictation.active == null))

        val normalTarget = checkNotNull(dictation.createTarget("note", InputType.TYPE_CLASS_TEXT, 0))
        assertTrue(palette.open(canEdit = dictation.active == null))

        checkNotNull(dictation.startDictation(normalTarget, sameEditor = true) { true })
        assertTrue(palette.syncAvailability(canEdit = dictation.active == null))
        assertFalse(palette.isOpen)

        dictation.cancelDictation {}
        assertTrue(palette.open(canEdit = dictation.active == null))

        dictation.onDeviceStateChanged(interactive = true, locked = true) {}
        val lockedTarget = dictation.createTarget("note", InputType.TYPE_CLASS_TEXT, 0)
        assertNull(lockedTarget)
        assertTrue(palette.syncAvailability(canEdit = lockedTarget != null && dictation.active == null))
        assertFalse(palette.isOpen)

        dictation.onStartInputView(0, 0, interactive = true, locked = false) {}
        assertTrue(palette.open(canEdit = dictation.createTarget("note", InputType.TYPE_CLASS_TEXT, 0) != null))
        dictation.onLeaveInput {}
        val afterLeave = dictation.createTarget("note", InputType.TYPE_CLASS_TEXT, 0)
        assertNull(afterLeave)
        assertTrue(palette.syncAvailability(canEdit = afterLeave != null))
        assertFalse(palette.isOpen)
    }

    private fun hasBalancedSurrogates(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return false
                i += 2
            } else if (ch.isLowSurrogate()) {
                return false
            } else {
                i += 1
            }
        }
        return true
    }
}
