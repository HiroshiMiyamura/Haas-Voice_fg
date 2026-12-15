package com.studioyebisu.haasandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.PersistableBundle
import org.json.JSONObject

internal val Context.voicePrefs: SharedPreferences
    get() = getSharedPreferences("voice", Context.MODE_PRIVATE)

internal val Context.showOnlyWhileTyping: Boolean
    get() = voicePrefs.getBoolean(VoiceText.INPUT_ONLY, true)

internal object VoiceText {
    const val INPUT_ONLY = "inputOnly"
    const val HAPTICS = "haptics"
    const val DROP_PERIOD = "dropPeriod"
    const val WORDS = "words"

    fun words(context: Context): Map<String, String> {
        val data = JSONObject(context.voicePrefs.getString(WORDS, "{}") ?: "{}")
        return data.keys().asSequence().associateWith { data.getString(it) }
    }

    fun saveWords(context: Context, words: Map<String, String>) {
        context.voicePrefs.edit().putString(WORDS, JSONObject(words).toString()).apply()
    }

    fun format(context: Context, raw: String) =
        format(raw, words(context), context.voicePrefs.getBoolean(DROP_PERIOD, false))

    fun format(raw: String, words: Map<String, String>, dropPeriod: Boolean): String {
        val phrases = words.keys.filter { it.isNotBlank() }.sortedByDescending(String::length)
        val source = raw.trim()
        val text = if (phrases.isEmpty()) {
            source
        } else buildString {
            var index = 0
            while (index < source.length) {
                val phrase = phrases.firstOrNull { source.startsWith(it, index) }
                if (phrase == null) {
                    append(source[index++])
                } else {
                    append(words.getValue(phrase))
                    index += phrase.length
                }
            }
        }
        return if (dropPeriod && text.length > 1) text.removeSuffix("。") else text
    }

    fun copy(context: Context, text: String): Boolean {
        if (text.isBlank()) return false
        val clip = ClipData.newPlainText("Haas Voice", text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        return try {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
