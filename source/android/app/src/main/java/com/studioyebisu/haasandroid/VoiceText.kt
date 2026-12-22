package com.studioyebisu.haasandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.PersistableBundle
import org.json.JSONObject

internal val Context.voicePrefs: SharedPreferences
    get() = getSharedPreferences("voice", Context.MODE_PRIVATE)

internal fun directAllowed(consent: Boolean, enabled: Boolean) = consent && enabled

internal val Context.directAllowed: Boolean
    get() = directAllowed(voicePrefs.getBoolean(VoiceText.DIRECT_CONSENT, false),
        voicePrefs.getBoolean(VoiceText.DIRECT_INPUT, false))

internal val Context.showOnlyWhileTyping: Boolean
    get() = voicePrefs.getBoolean(VoiceText.INPUT_ONLY, true)

internal object VoiceText {
    const val INPUT_ONLY = "inputOnly"
    const val DIRECT_INPUT = "directInput"
    const val DIRECT_CONSENT = "directConsentV1"
    const val HAPTICS = "haptics"
    const val DROP_PERIOD = "dropPeriod"
    const val WORDS = "words"
    const val FLOATING_AUTO_CLIP_MODE = "floating_auto_clip_mode"
    const val FLOATING_AUTO_PASTE_MODE = "floating_auto_paste_mode"
    const val FLOATING_TERMUX_X11_MODE = "floating_termux_x11_mode"
    const val TERMUX_X11_INJECT_MODE = "termux_x11_inject_mode"
    const val FLOATING_FILLER_REMOVAL = "floating_filler_removal"

    // injectResult modes for clipboard_and_paste path
    const val INJECT_COMMIT = "commit"
    const val INJECT_CLIPBOARD_PASTE = "clipboard_paste"

    fun words(context: Context): Map<String, String> {
        val data = JSONObject(context.voicePrefs.getString(WORDS, "{}") ?: "{}")
        return data.keys().asSequence().associateWith { data.getString(it) }
    }

    fun saveWords(context: Context, words: Map<String, String>) {
        context.voicePrefs.edit().putString(WORDS, JSONObject(words).toString()).apply()
    }

    // --- Custom filler word management ---
    const val FILLER_WORDS = "filler_words"

    /** Load custom filler words as a List<String>. */
    fun fillerWords(context: Context): List<String> {
        return FillerFilter.loadCustomFillers(context)
    }

    /** Save custom filler words (replaces the entire list). */
    fun saveFillerWords(context: Context, words: List<String>) {
        FillerFilter.saveCustomFillers(context, words)
    }

    fun format(context: Context, raw: String) =
        format(raw, TechDictionary.current(context), context.voicePrefs.getBoolean(DROP_PERIOD, false))

    fun format(raw: String, words: Map<String, String>, dropPeriod: Boolean) =
        format(raw, TermMatcher(emptyMap(), words), dropPeriod)

    private fun format(raw: String, matcher: TermMatcher, dropPeriod: Boolean): String {
        val text = matcher.replace(raw.trim())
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
