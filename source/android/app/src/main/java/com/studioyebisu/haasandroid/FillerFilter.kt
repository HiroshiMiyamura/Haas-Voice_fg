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
 *
 * Loop-removes until no more change to handle consecutive fillers.
 */
internal object FillerFilter {

    // Filler words to remove at sentence boundaries
    private val FILLERS = listOf(
        "えーと", "えっと", "えー",
        "あのー", "あのう", "あー",
        "うーん", "うんー", "んー",
        "まあ", "まぁ",
    )

    // Filler words that are followed by punctuation and can appear mid-sentence
    // e.g. 「あの、」→「あの」 acts as a filler before a comma
    private val PUNCTUATION_BOUNDARY_FILLERS = listOf(
        "あの、", "あのー、", "あのう、",
    )

    /**
     * Apply filler removal to the given text.
     * Returns the cleaned text, or the original if no change was needed.
     * If the result is blank, the caller should skip sending/pasting and log it.
     */
    fun apply(text: String): String {
        val original = text

        var result = text

        // Loop until stable: repeated passes remove consecutive fillers
        while (true) {
            val before = result
            result = removeBoundaryFillers(result)
            result = removePunctuationBoundaryFillers(result)
            // Normalize whitespace after each pass
            result = result.replace(Regex("[\\s]+"), " ").trim()
            if (result == before) break
        }

        // Post-processing: trim leading punctuation
        result = result.replace(Regex("^[、。!?！？「']+"), "").trim()

        when {
            result.isEmpty() && original.isNotEmpty() -> {
                Log.d("HaasDiag", "FillerFilter: skipped (fully filtered) — was '${original.trim()}'")
            }
            result != original -> {
                Log.d("HaasDiag", "FillerFilter: applied — '${original.trim()}' → '$result' (len ${original.length}→${result.length})")
            }
        }

        return result
    }

    /** Removes boundary fillers (start of string, after punctuation, or surrounded by whitespace). */
    private fun removeBoundaryFillers(text: String): String {
        val pattern = Regex(
            "(^|[。、！！？「\\s])(${FILLERS.joinToString("|") { Regex.escape(it) }})(?=[。、！？「\\s]|$)"
        )
        return pattern.replace(text) { match ->
            match.groups[1]?.value ?: ""
        }
    }

    /** Removes fillers that end with a comma (e.g. 「あの、」「あのー、」). */
    private fun removePunctuationBoundaryFillers(text: String): String {
        val pattern = Regex("(^|[。、！！？「\\s])(${Regex.escape(PUNCTUATION_BOUNDARY_FILLERS.joinToString("|"))})(?=[\\s]|$)")
        return pattern.replace(text) { match ->
            match.groups[1]?.value ?: ""
        }
    }

    /** Returns true if the filter would change the text (used to skip unnecessary re-processing). */
    fun hasFiller(text: String): Boolean = apply(text) != text
}
