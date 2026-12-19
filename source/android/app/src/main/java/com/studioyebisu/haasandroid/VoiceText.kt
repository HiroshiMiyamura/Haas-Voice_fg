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
    const val DIRECT_INPUT = "directInput"
    const val HAPTICS = "haptics"
    const val DROP_PERIOD = "dropPeriod"
    const val WORDS = "words"
    const val TERMUX_X11_INJECT_MODE = "termux_x11_inject_mode"
    const val FLOATING_TERMUX_X11_MODE = "floating_termux_x11_mode"
    const val FLOATING_AUTO_CLIP_MODE = "floating_auto_clip_mode"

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

    /**
     * Inject recognized text into an InputConnection.
     * Used by injectResult when clipboard_and_paste mode requires actual paste.
     */
    internal fun injectViaInputConnection(
        connection: android.view.inputmethod.InputConnection,
        text: String,
    ): Boolean {
        return try {
            connection.finishComposingText()
            connection.commitText(text, 1)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * Inject text via clipboard + paste, suitable for Termux:X11 environments.
     * Saves original clipboard, sets voice text, attempts paste.
     * Returns true if clipboard was set successfully (paste may still fail).
     */
    internal fun injectViaClipboardPaste(
        context: Context,
        connection: android.view.inputmethod.InputConnection,
        text: String,
    ): Boolean {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val originalClip = clipboard.primaryClip
        val originalItem = originalClip?.getItemAt(0)?.text

        val clip = ClipData.newPlainText("Haas Voice", text)
        var clipOk = false
        try {
            clipboard.setPrimaryClip(clip)
            clipOk = true
        } catch (_: RuntimeException) {
            return false
        }

        val pasteOk = connection.performContextMenuAction(android.R.id.paste)

        // Restore original clipboard after a short delay (non-blocking)
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        mainHandler.postDelayed({
            try {
                if (originalItem != null) {
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("haas_restored", originalItem),
                    )
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("haas_restored", ""))
                }
            } catch (_: Exception) {
                // ignore restore failures
            }
        }, 500)

        return clipOk && pasteOk
    }
}
