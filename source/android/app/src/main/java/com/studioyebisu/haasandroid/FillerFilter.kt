package com.studioyebisu.haasandroid

import android.content.Context
import android.util.Log
import org.json.JSONArray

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
 *
 * Custom fillers (stored in SharedPreferences under "filler_words")
 * are merged with the built-in defaults at apply time, so changes
 * take effect immediately without restart.
 */
internal object FillerFilter {

    // Filler words to remove at sentence boundaries (unchangeable default)
    private val DEFAULT_FILLERS = listOf(
        "えーと", "えっと", "えー",
        "あのー", "あのう", "あー",
        "うーん", "うんー", "んー",
        "まあ", "まぁ",
    )

    // Filler words that are followed by punctuation and can appear mid-sentence
    // e.g. 「あの、」→「あの」 acts as a filler before a comma
    private val DEFAULT_PUNCTUATION_FILLERS = listOf(
        "あの、", "あのー、", "あのう、",
    )

    // Internal helper: combine defaults and custom fillers
    private fun allBoundaryFillers(context: Context?): List<String> {
        val custom = context?.let { loadCustomFillers(it) }.orEmpty()
        return DEFAULT_FILLERS + custom
    }

    private fun allPunctuationFillers(context: Context?): List<String> {
        val custom = context?.let { loadCustomFillers(it) }.orEmpty()
        return DEFAULT_PUNCTUATION_FILLERS + custom
    }

    /**
     * Apply filler removal to the given text.
     *
     * @param context optional: when present, custom fillers from SharedPreferences
     *                are merged.  Pass null for default-only mode (used by unit tests).
     * @returns the cleaned text, or the original if no change was needed.
     */
    @JvmOverloads
    fun apply(context: Context? = null, text: String): String {
        val original = text
        val boundaryFillers = allBoundaryFillers(context)
        val punctuationFillers = allPunctuationFillers(context)

        var result = text

        // Loop until stable: repeated passes remove consecutive fillers
        while (true) {
            val before = result
            result = removeBoundaryFillers(result, boundaryFillers)
            result = removePunctuationBoundaryFillers(result, punctuationFillers)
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
    private fun removeBoundaryFillers(text: String, fillers: List<String>): String {
        val pattern = Regex(
            "(^|[。、！！？「\\s])(${fillers.joinToString("|") { Regex.escape(it) }})(?=[。、！？「\\s]|$)"
        )
        return pattern.replace(text) { match ->
            match.groups[1]?.value ?: ""
        }
    }

    /** Removes fillers that end with a comma (e.g. 「あの、」「あのー、」). */
    private fun removePunctuationBoundaryFillers(text: String, punctuationFillers: List<String>): String {
        val pattern = Regex("(^|[。、！！？「\\s])(${Regex.escape(punctuationFillers.joinToString("|"))})(?=[\\s]|$)")
        return pattern.replace(text) { match ->
            match.groups[1]?.value ?: ""
        }
    }

    /** Returns true if the filter would change the text (used to skip unnecessary re-processing). */
    fun hasFiller(text: String): Boolean = apply(null, text) != text

    // -----------------------------------------------------------------
    // Custom filler word persistence (SharedPreferences, JSONArray)
    // -----------------------------------------------------------------

    /** Load custom filler words from SharedPreferences as a List<String>. */
    internal fun loadCustomFillers(context: Context): List<String> {
        return try {
            val json = context.voicePrefs.getString(VoiceText.FILLER_WORDS, null)
            if (json.isNullOrBlank()) emptyList() else {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { arr.getString(it).takeIf { s -> s.isNotBlank() } }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Save custom filler words to SharedPreferences as a JSON array string. */
    internal fun saveCustomFillers(context: Context, custom: List<String>) {
        try {
            val json = JSONArray().apply { custom.filter { it.isNotBlank() }.forEach { this.put(it) } }
            context.voicePrefs.edit().putString(VoiceText.FILLER_WORDS, json.toString()).apply()
        } catch (_: Exception) {
            // silent failure — defaults still work
        }
    }
}
