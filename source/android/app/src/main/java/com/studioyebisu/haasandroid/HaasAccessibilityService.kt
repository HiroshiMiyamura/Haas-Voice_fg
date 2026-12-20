package com.studioyebisu.haasandroid

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors

class HaasAccessibilityService : AccessibilityService() {
    companion object {
        internal var instance: HaasAccessibilityService? = null
            private set
        internal val listeners = mutableSetOf<() -> Unit>()
        private val reading = Executors.newSingleThreadExecutor { Thread(it, "HaasFieldCheck") }

        internal fun disableForUser(): Boolean {
            val service = instance ?: return false
            service.editor.clear()
            return try {
                service.disableSelf()
                true
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    internal class Target(val owner: HaasAccessibilityService, val stamp: DirectEditor.Stamp) {
        var anchor: ImeEditorSnapshot? = null
    }

    internal sealed interface Destination {
        data object Blocked : Destination
        data object Missing : Destination
        data class Editable(val target: Target) : Destination
    }

    internal sealed interface Result {
        data object NotWritten : Result
        data object Unconfirmed : Result
        data class Inserted(val undo: Undo?) : Result
    }

    internal data class Undo(
        val owner: HaasAccessibilityService,
        val stamp: DirectEditor.Stamp,
        val before: ImeEditorSnapshot,
        val inserted: String,
    )

    private val main = Handler(Looper.getMainLooper())
    internal val editor = DirectEditor()
    private var readingField = false
    private val accessChanged = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!directAllowed && (key == null || key == VoiceText.DIRECT_INPUT || key == VoiceText.DIRECT_CONSENT)) {
            editor.clear()
            refresh()
        }
    }
    internal fun owns(stamp: DirectEditor.Stamp) = directAllowed && instance === this && editor.stamp == stamp
    internal val editing get() = editor.editing
    internal val restricted get() = editor.restricted

    private fun refresh() = listeners.toList().forEach { it() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        voicePrefs.registerOnSharedPreferenceChangeListener(accessChanged)
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            if (!voicePrefs.getBoolean(VoiceText.DIRECT_CONSENT, false)) return
            if (!directAllowed) {
                editor.copyOnly(attribute.inputType, attribute.imeOptions)
                refresh()
                return
            }
            editor.focus(attribute.packageName, attribute.inputType, attribute.imeOptions,
                attribute.initialSelStart, attribute.initialSelEnd)
            refresh()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editor.clear()
            refresh()
        }

        override fun onUpdateSelection(
            oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
            candidatesStart: Int, candidatesEnd: Int,
        ) {
            super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
            if (directAllowed) editor.selection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        }
    }

    override fun onInterrupt() {
        editor.clear()
        refresh()
    }

    private fun disconnect() {
        voicePrefs.unregisterOnSharedPreferenceChangeListener(accessChanged)
        editor.clear()
        if (instance === this) {
            instance = null
            refresh()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun unlocked() = directAllowed && instance === this && FloatingVoiceService.isRunning &&
        isDictationUnlocked() && !HaasInputMethodService.visible

    @RequiresApi(33)
    internal fun connection(session: Long): InputMethod.AccessibilityInputConnection? {
        if (session != editor.stamp.session || !unlocked() || !editor.canRead()) return null
        val method = inputMethod ?: return null
        if (!method.currentInputStarted) return null
        val info = method.currentInputEditorInfo ?: return null
        if (!editor.accepts(info.packageName, info.inputType, info.imeOptions)) return null
        return method.currentInputConnection
    }

    /** Returns the current active InputConnection and a reason string describing the connection status.
     * Skips session check — designed to get the live active IME connection. */
    @RequiresApi(33)
    internal fun currentConnectionWithReason(): Pair<InputMethod.AccessibilityInputConnection?, String> {
        if (!unlocked()) return (null to "not_unlocked")
        if (!editor.canRead()) return (null to "cannot_read")
        val method = inputMethod ?: return (null to "no_input_method")
        if (!method.currentInputStarted) return (null to "input_not_started")
        val info = method.currentInputEditorInfo ?: return (null to "no_editor_info")
        if (!editor.accepts(info.packageName, info.inputType, info.imeOptions)) return (null to "package_not_accepted")
        val conn = method.currentInputConnection
        return (conn to if (conn != null) "ok" else "no_connection")
    }

    /** Returns the live active InputConnection — bypasses ALL checks (session, canRead, canRead).
     * Used when DirectEditor state is completely irrelevant but the IME connection is alive (e.g. Termux:X11).
     * Returns Pair<connection, reason> where reason explains why it failed, or "ok" if success. */
    @RequiresApi(33)
    internal fun liveConnectionWithBypassCanRead(): Pair<InputMethod.AccessibilityInputConnection?, String> {
        val method = inputMethod ?: return (null to "no_input_method")
        if (!method.currentInputStarted) return (null to "input_not_started")
        val info = method.currentInputEditorInfo ?: return (null to "no_editor_info")
        val conn = method.currentInputConnection
        return (conn to if (conn != null) "ok" else "no_connection")
    }

    /** Returns the raw active InputConnection — no checks at all.
     * Only for cases where we need to bypass everything (e.g. Termux:X11 commit). */
    @RequiresApi(33)
    internal fun rawLiveConnection(): InputMethod.AccessibilityInputConnection? {
        val method = inputMethod ?: return null
        if (!method.currentInputStarted) return null
        return method.currentInputConnection
    }

    /** Inserts text via InputConnection.commitText using the raw live connection.
     * Returns Pair<success, reason>. */
    @RequiresApi(33)
    internal fun commitTextViaRawLive(text: String): Pair<Boolean, String> {
        val conn = rawLiveConnection() ?: return (false to "no_connection")
        return try {
            conn.commitText(text, 1, null)
            (true to "ok")
        } catch (_: RuntimeException) {
            (false to "commitText_exception")
        }
    }

    /** Sends a paste key event via reflection — tries KEYCODE_PASTE and Ctrl+Shift+V fallback.
     * Uses reflection to access getCurrentConnection() and performKeyEvent() (API 33+). */
    @RequiresApi(33)
    internal fun sendPasteKeyEvent(): Pair<Boolean, String> {
        val method = inputMethod ?: return (false to "no_input_method")
        // Get currentInputConnection via getCurrentConnection() reflection (API 33+)
        val conn = try {
            val getConnMethod = method::class.java.getMethod("getCurrentConnection")
            getConnMethod.invoke(method) as? android.view.inputmethod.InputConnection
        } catch (_: Exception) {
            null
        } ?: return (false to "no_connection")

        // Try KEYCODE_PASTE via reflection (API 34+, might not exist on all devices)
        val pasteOk = try {
            val pasteKeyEvent = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_PASTE)
            val keyEventMethod = conn::class.java.getMethod("performKeyEvent", android.view.KeyEvent::class.java)
            keyEventMethod.invoke(conn, pasteKeyEvent) as? Boolean == true
        } catch (_: Exception) {
            false
        }

        return if (pasteOk) {
            (true to "KEYCODE_PASTE")
        } else {
            // Try Ctrl+Shift+V via reflection
            try {
                val shiftDown = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_SHIFT_LEFT)
                val vDown = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_V)
                val vUp = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_V)
                val shiftUp = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_SHIFT_LEFT)
                val keyEventMethod = conn::class.java.getMethod("performKeyEvent", android.view.KeyEvent::class.java)
                keyEventMethod.invoke(conn, shiftDown)
                keyEventMethod.invoke(conn, vDown)
                keyEventMethod.invoke(conn, vUp)
                keyEventMethod.invoke(conn, shiftUp)
                (true to "Ctrl+Shift+V")
            } catch (_: Exception) {
                (false to "keyEvent_failed")
            }
        }
    }

    internal fun destination(): Destination {
        if (!unlocked() || restricted) return Destination.Blocked
        val stamp = editor.stamp
        if (Build.VERSION.SDK_INT < 33 || connection(stamp.session) == null) return Destination.Missing
        return Destination.Editable(Target(this, stamp))
    }

    private fun read(session: Long, done: (ImeEditorSnapshot?) -> Unit) {
        if (Build.VERSION.SDK_INT < 33 || readingField) return done(null)
        val input = connection(session) ?: return done(null)
        val stamp = editor.stamp
        val length = ImeEditorSnapshot.CONTEXT_LENGTH
        readingField = true
        reading.execute {
            val part = try {
                if (directAllowed) input.getSurroundingText(length, length, 0) else null
            } catch (_: RuntimeException) {
                null
            }
            main.post {
                readingField = false
                if (part == null || stamp != editor.stamp || connection(session) == null) done(null)
                else done(editor.snapshot(part.text, part.offset, part.selectionStart, part.selectionEnd))
            }
        }
    }

    internal fun capture(target: Target, active: () -> Boolean) {
        if (target.stamp != editor.stamp || !active()) return
        read(target.stamp.session) {
            if (active() && target.stamp == editor.stamp) target.anchor = it
        }
    }

    internal fun insert(target: Target, text: String, active: () -> Boolean, done: (Result) -> Unit) {
        val before = target.anchor
        val stamp = target.stamp
        if (Build.VERSION.SDK_INT < 33 || !active() || before == null || stamp != editor.stamp ||
            text.isBlank() || text.length > 16_384 || before.start > Int.MAX_VALUE - text.length
        ) return done(Result.NotWritten)
        read(stamp.session) { current ->
            val input = connection(stamp.session)
            if (!active() || before != current || input == null || stamp != editor.stamp) {
                done(Result.NotWritten)
                return@read
            }
            try {
                input.commitText(text, 1, null)
            } catch (_: RuntimeException) {
                done(Result.Unconfirmed)
                return@read
            }
            val expected = DirectEditor.afterCommit(before, text)
            verify(stamp.session, expected, active) { ok ->
                if (!ok) done(Result.Unconfirmed)
                else {
                    val undo = if (text.length <= DirectEditor.MAX_SELECTION) Undo(this, editor.stamp, before, text)
                        else null
                    done(Result.Inserted(undo))
                }
            }
        }
    }

    internal fun undo(operation: Undo, active: () -> Boolean, done: (Boolean) -> Unit) {
        val stamp = operation.stamp
        val before = operation.before
        if (Build.VERSION.SDK_INT < 33 || !active() || editor.stamp != stamp) return done(false)
        val expected = DirectEditor.afterCommit(before, operation.inserted)
        read(stamp.session) { current ->
            val input = connection(stamp.session)
            if (!active() || current != expected || input == null || stamp != editor.stamp) {
                done(false)
                return@read
            }
            try {
                input.setSelection(before.start, expected.start)
            } catch (_: RuntimeException) {
                done(false)
                return@read
            }
            val selected = before.copy(end = expected.start, selected = operation.inserted)
            verify(stamp.session, selected, active) { matches ->
                val live = connection(stamp.session)
                if (!matches || !active() || live == null) {
                    done(false)
                    return@verify
                }
                try {
                    live.commitText(before.selected, 1, null)
                    if (before.start != before.end) live.setSelection(before.start, before.end)
                } catch (_: RuntimeException) {
                    done(false)
                    return@verify
                }
                verify(stamp.session, before, active, done)
            }
        }
    }

    private fun verify(session: Long, expected: ImeEditorSnapshot, active: () -> Boolean, done: (Boolean) -> Unit) {
        val delays = longArrayOf(48, 95, 180, 320)
        fun checkAt(index: Int) {
            main.postDelayed({
                if (!active() || session != editor.stamp.session) return@postDelayed done(false)
                read(session) { current ->
                    if (current == expected && active()) done(true)
                    else if (!active() || index == delays.lastIndex || session != editor.stamp.session) done(false)
                    else checkAt(index + 1)
                }
            }, delays[index])
        }
        checkAt(0)
    }
}
