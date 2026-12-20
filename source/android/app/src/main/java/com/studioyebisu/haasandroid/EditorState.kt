package com.studioyebisu.haasandroid

import android.text.InputType
import android.view.inputmethod.EditorInfo

internal data class EditorState(val text: String, val start: Int, val end: Int) {
    val from get() = minOf(start, end)
    val to get() = maxOf(start, end)

    fun replaced(replacement: String): EditorState? {
        if (from < 0 || to > text.length || splitsPair(from) || splitsPair(to)) return null
        val next = from + replacement.length
        return EditorState(text.replaceRange(from, to, replacement), next, next)
    }

    private fun splitsPair(offset: Int): Boolean =
        offset > 0 && offset < text.length &&
            text[offset - 1].isHighSurrogate() && text[offset].isLowSurrogate()
}

internal fun privateField(inputType: Int): Boolean {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        else -> false
    }
}

internal fun allowsImeDictation(inputType: Int, imeOptions: Int): Boolean {
    if (privateField(inputType)) return false
    if (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
    val cls = inputType and InputType.TYPE_MASK_CLASS
    if (cls != InputType.TYPE_CLASS_TEXT && inputType != 0) return false
    return when (inputType and InputType.TYPE_MASK_VARIATION) {
        InputType.TYPE_TEXT_VARIATION_NORMAL,
        InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
        InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
        InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
        InputType.TYPE_TEXT_VARIATION_PERSON_NAME,
        InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
        InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
        -> true
        else -> false
    }
}

internal data class ImeEditorSnapshot(
    val start: Int,
    val end: Int,
    val before: String,
    val selected: String,
    val after: String,
) {
    fun afterCommit(text: String): ImeEditorSnapshot {
        val cursor = start + text.length
        return ImeEditorSnapshot(cursor, cursor, before + text, "", after)
    }

    companion object {
        const val CONTEXT_LENGTH = 24

        fun fromText(
            text: CharSequence,
            offset: Int,
            selectionStart: Int,
            selectionEnd: Int,
            beforeLength: Int = CONTEXT_LENGTH,
        ): ImeEditorSnapshot? {
            val start = minOf(selectionStart, selectionEnd)
            val end = maxOf(selectionStart, selectionEnd)
            if (offset < 0 || offset > Int.MAX_VALUE - text.length || beforeLength < 0 ||
                !DirectEditor.validSelection(start, end) || end > text.length
            ) return null
            if (splitsSurrogatePair(text, start) || splitsSurrogatePair(text, end)) return null
            return ImeEditorSnapshot(
                offset + start,
                offset + end,
                text.subSequence((start - beforeLength).coerceAtLeast(0), start).toString(),
                text.subSequence(start, end).toString(),
                text.subSequence(end, end + minOf(CONTEXT_LENGTH, text.length - end)).toString(),
            )
        }

        fun fromBoundedParts(
            selectionStart: Int,
            selectionEnd: Int,
            before: CharSequence?,
            selected: CharSequence?,
            after: CharSequence?,
            beforeLength: Int = CONTEXT_LENGTH,
        ): ImeEditorSnapshot? {
            if (beforeLength < 0 || before == null || after == null) return null
            val start = minOf(selectionStart, selectionEnd)
            val end = maxOf(selectionStart, selectionEnd)
            if (!DirectEditor.validSelection(start, end)) return null
            val selectedLength = end - start
            val selectedText = if (selectedLength == 0) "" else selected?.toString() ?: return null
            if (selectedText.length != selectedLength) return null

            val expectedBeforeLength = minOf(start, beforeLength)
            if (before.length < expectedBeforeLength) return null
            val beforeText = before.subSequence(before.length - expectedBeforeLength, before.length).toString()
            val afterText = after.subSequence(0, minOf(CONTEXT_LENGTH, after.length)).toString()

            val afterStart = selectedText.ifEmpty { afterText }
            if (joinsSurrogatePair(beforeText, afterStart)) return null
            val beforeEnd = selectedText.ifEmpty { beforeText }
            if (joinsSurrogatePair(beforeEnd, afterText)) return null

            return ImeEditorSnapshot(start, end, beforeText, selectedText, afterText)
        }

        private fun splitsSurrogatePair(text: CharSequence, offset: Int): Boolean =
            offset in 1 until text.length &&
                text[offset - 1].isHighSurrogate() && text[offset].isLowSurrogate()

        private fun joinsSurrogatePair(left: CharSequence, right: CharSequence): Boolean =
            left.isNotEmpty() && right.isNotEmpty() &&
                left[left.length - 1].isHighSurrogate() && right[0].isLowSurrogate()
    }
}
