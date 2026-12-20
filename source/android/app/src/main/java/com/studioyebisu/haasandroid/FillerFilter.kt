package com.studioyebisu.haasandroid

import android.util.Log

/**
 * Lightweight offline filler removal filter.
 *
 * Removes filler words that appear at the beginning of a sentence,
 * after punctuation, or separated by whitespace — but only when
 * followed by punctuation or whitespace (i.e. truly acting as a filler,
 * not as a real word).
 *
 * Known false positives (not removed):
 *   ちょっと, なんか, その, あと, 一応 — these are real words
 *   and are distinguished by context.
 */
internal object FillerFilter {

    private val FILLERS = listOf(
        "えーと", "えっと", "えーと", "えー",
        "あのー", "あのう", "あー",
        "うーん", "うんー", "んー",
        "まあ", "まぁ",
    )

    /**
     * Apply filler removal to the given text.
     * Returns the cleaned text, or the original if no change was needed.
     * If the result is blank, the caller should skip sending/pasting and log it.
     */
    @Suppress("SameParameterValue")
    fun apply(text: String): String {
        val original = text
        var result = text

        // Replace fillers only when they appear at sentence boundaries:
        //   - Start of string, or after punctuation (。、！、！？「)
        //   - Followed by punctuation (。、！、！？「) or whitespace (full-width or half-width space)
        val fillerPattern = Regex(
            "(^|[。、！！？「\\s])(${FILLERS.joinToString("|") { Regex.escape(it) }})(?=[。、！？「\\s]|$)"
        )
        result = fillerPattern.replace(result) { match ->
            match.groups[1]?.value ?: ""
        }

        // Post-processing: trim leading punctuation and normalize whitespace
        result = result
            .replace(Regex("^+[、。!?！？」']+"), "")
            .replace(Regex("[\\s]+"), " ")
            .trim()

        if (result.isEmpty() && original.isNotEmpty()) {
            Log.d("HaasDiag", "FillerFilter: text fully filtered — was '${original.trim()}', returning empty")
            return ""
        }

        if (result != original) {
            Log.d("HaasDiag", "FillerFilter: applied — '${original.trim()}' → '$result' (len ${original.length}→${result.length})")
        }

        return result
    }

    /** Returns true if the filter would change the text (used to skip unnecessary re-processing). */
    fun hasFiller(text: String): Boolean = apply(text) != text
}
