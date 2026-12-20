package com.studioyebisu.haasandroid

internal class DirectEditor {
    data class Stamp(val session: Long, val revision: Long)
    private var session = 0L
    private var revision = 0L
    private var start = -1
    private var end = -1
    private var composing = false
    internal var packageName: String? = null
    var restricted = false
        private set
    val editing get() = packageName != null && !restricted
    val stamp get() = Stamp(session, revision)

    fun focus(name: String?, inputType: Int, options: Int, first: Int, last: Int) {
        clear()
        packageName = name?.takeIf { it.isNotBlank() }
        restricted = packageName == null || !allowsImeDictation(inputType, options)
        if (!restricted) {
            start = first
            end = last
        }
    }

    fun clear() {
        session++
        revision++
        packageName = null
        start = -1
        end = -1
        composing = false
        restricted = false
    }

    fun selection(first: Int, last: Int, composingStart: Int, composingEnd: Int) {
        if (!editing) return
        val next = composingStart >= 0 && composingEnd > composingStart
        if (start != first || end != last || next != composing) revision++
        start = first
        end = last
        composing = next
    }

    fun accepts(name: String?, inputType: Int, options: Int) =
        editing && name == packageName && allowsImeDictation(inputType, options)

    fun canRead() = editing && !composing && validSelection(start, end)

    fun snapshot(text: CharSequence, offset: Int, first: Int, last: Int): ImeEditorSnapshot? {
        if (!canRead() || !validSelection(first, last)) return null
        val base = if (offset >= 0) offset else minOf(start, end) - minOf(first, last)
        if (base < 0 || base > Int.MAX_VALUE - text.length) return null
        val result = ImeEditorSnapshot.fromText(text, base, first, last) ?: return null
        if (result.start != minOf(start, end) || result.end != maxOf(start, end)) return null
        return result
    }

    companion object {
        const val MAX_SELECTION = 512

        fun validSelection(first: Int, last: Int) =
            first >= 0 && last >= 0 && maxOf(first, last) - minOf(first, last) <= MAX_SELECTION

        fun afterCommit(before: ImeEditorSnapshot, text: String): ImeEditorSnapshot {
            val cursor = before.start + text.length
            return ImeEditorSnapshot(cursor, cursor,
                (before.before + text).takeLast(ImeEditorSnapshot.CONTEXT_LENGTH), "", before.after)
        }
    }
}
