package com.studioyebisu.haasandroid

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.Dialog
import android.util.Log
import android.view.ContextThemeWrapper
import android.widget.Toast
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.studioyebisu.haasandroid.HaasAccessibilityService.Destination
import com.studioyebisu.haasandroid.HaasAccessibilityService.Result as WriteResult
import java.io.FileDescriptor
import java.io.PrintWriter

class FloatingVoiceService : Service() {
    companion object {
        const val ACTION_STOP = "com.studioyebisu.haasandroid.FLOATING_STOP"
        const val ACTION_PAUSE = "com.studioyebisu.haasandroid.FLOATING_PAUSE"
        const val ACTION_SET_AUTO_PASTE_MODE = "com.studioyebisu.haasandroid.SET_AUTO_PASTE_MODE"
        private const val CHANNEL = "haas_floating_voice"
        private const val NOTIFICATION = 4001
        private const val PAUSED_NOTIFICATION = 4002

        internal var isRunning = false
            private set
        internal var onRunningChanged: (() -> Unit)? = null
    }

    private sealed interface State {
        data object Idle : State
        data class Recording(val destination: Destination) : State
        data class Processing(val destination: Destination) : State
        class Writing : State
        data class Success(val undo: HaasAccessibilityService.Undo) : State
        data class Copy(val text: String) : State
        data class Feedback(val text: String) : State
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var window: FloatingWindow
    private lateinit var pill: VoicePill
    private lateinit var session: DictationSession
    private lateinit var press: MicPress
    private val hold = Runnable {
        if (press.hold() == MicPress.Action.START_HOLD) {
            pill.primary.alpha = 1f
            if (!canStartPress() || !begin()) press.up(0, true)
        }
    }
    private var state: State = State.Idle
    private var active = false
    private var lastKnownPkg: String? = null
    private var pauseRequested = false
    private var pressedAt = 0L
    private var quickWord: Dialog? = null
    private var firstFrameMs = -1L
    private var stoppedAt = 0L
    private var lastLatency: String? = null
    private val reset = object : Runnable {
        override fun run() {
            if (press.tracking && (state is State.Success || state is State.Feedback)) {
                main.postDelayed(this, MicPress.HOLD_MS)
            } else change(State.Idle)
        }
    }
    private val refresh: () -> Unit = {
        if (active) window.recheckKeyboard()
        syncVisibility()
    }
    private val preferencesChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == VoiceText.INPUT_ONLY) syncVisibility()
        if ((key == VoiceText.DIRECT_INPUT || key == VoiceText.DIRECT_CONSENT) && active) {
            clearPress()
            if (state != State.Idle) cancel()
            syncVisibility()
            // Link DIRECT_INPUT toggle to FLOATING_AUTO_PASTE_MODE:
            // ON → enable clipboard_and_paste, OFF → revert to clipboard_only
            val directOn = voicePrefs.getBoolean(VoiceText.DIRECT_INPUT, true)
            val currentPasteMode = voicePrefs.getString(VoiceText.FLOATING_AUTO_PASTE_MODE, "clipboard_only")
            val newPasteMode = if (directOn) "clipboard_and_paste" else "clipboard_only"
            if (currentPasteMode != newPasteMode) {
                voicePrefs.edit().putString(VoiceText.FLOATING_AUTO_PASTE_MODE, newPasteMode).apply()
                Log.d("HaasDiag", "FloatingVoiceService.preferencesChanged: DIRECT_INPUT=$directOn -> FLOATING_AUTO_PASTE_MODE=$newPasteMode")
            }
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                quickWord?.dismiss()
                clearPress()
                cancel()
                window.setVisible(false)
            } else refresh()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun dump(fd: FileDescriptor, writer: PrintWriter, args: Array<out String>?) {
        super.dump(fd, writer, args)
        if (::window.isInitialized) {
            writer.println("HaasVoice adjusted_presses=${window.root.adjustedPresses}")
            if (BuildConfig.DEBUG || args?.contains("visibility") == true) {
                writer.println("HaasFloat keyboard=${window.keyboardVisible} visible=${window.root.isShown}")
            }
        }
        lastLatency?.let { writer.println("HaasVoiceLatency $it") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            pauseRequested = active
            if (active) session.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        // Handle intent to switch auto-paste mode (for testing via MainActivity or Notification)
        if (intent?.action == ACTION_SET_AUTO_PASTE_MODE) {
            val mode = intent.getStringExtra("mode")
            if (mode != null) {
                voicePrefs.edit().putString(VoiceText.FLOATING_AUTO_PASTE_MODE, mode).apply()
                Log.d("HaasDiag", "FloatingVoiceService.onStartCommand: mode switched to $mode")
                notice(if (mode == "clipboard_and_paste") "自動ペースト有効" else "自動ペースト無効")
            }
        }
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this) ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (active) return START_NOT_STICKY
        try {
            startNotification()
            window = FloatingWindow(this, ::syncVisibility)
            pill = VoicePill(window.root)
            session = DictationSession(
                applicationContext,
                onReady = {
                    firstFrameMs = SystemClock.elapsedRealtime() - pressedAt
                    pill.haptic()
                },
                onLevel = { level, elapsed ->
                    if (isDictationUnlocked()) pill.level(level, elapsed) else syncVisibility()
                },
                onProcessing = {
                    stoppedAt = SystemClock.elapsedRealtime()
                    val recording = state as? State.Recording
                    if (recording != null) change(State.Processing(recording.destination))
                },
                onResult = ::deliver,
                onError = {
                    if (isDictationUnlocked()) notice(it.removeSuffix("。")) else syncVisibility()
                },
            )
            bindGesture()
            window.attach()
            ContextCompat.registerReceiver(
                this, screenReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            active = true
            HaasAccessibilityService.listeners.add(refresh)
            HaasInputMethodService.onVisibilityChanged = refresh
            voicePrefs.registerOnSharedPreferenceChangeListener(preferencesChanged)
            isRunning = true
            getSystemService(NotificationManager::class.java).cancel(PAUSED_NOTIFICATION)
            onRunningChanged?.invoke()
            syncVisibility()
            if (!HaasEngine.isLoaded) HaasEngine.submit { HaasEngine.ensureLoaded(applicationContext) }
        } catch (_: SecurityException) {
            return failedStart()
        } catch (_: WindowManager.BadTokenException) {
            return failedStart()
        } catch (_: IllegalStateException) {
            return failedStart()
        }
        return START_NOT_STICKY
    }

    private fun failedStart(): Int {
        stopSelf()
        return START_NOT_STICKY
    }

    private fun shouldShow(): Boolean {
        if (quickWord != null) return false
        val direct = HaasAccessibilityService.instance?.takeIf { voicePrefs.getBoolean(VoiceText.DIRECT_CONSENT, false) }
        val directEditor = direct?.editing?.takeIf { directAllowed }
        val restricted = direct?.restricted == true
        val result = showFloatingMic(
            inputOnly = showOnlyWhileTyping,
            keyboardVisible = window.keyboardVisible,
            directEditor = directEditor,
            restricted = restricted,
            unlocked = isDictationUnlocked(),
            voiceKeyboard = HaasInputMethodService.visible,
        )
        Log.d("HaasDiag", "FloatingVoiceService.shouldShow: inputOnly=$showOnlyWhileTyping keyboardVisible=${window.keyboardVisible} directEditor=$directEditor restricted=$restricted unlocked=${isDictationUnlocked()} voiceKeyboard=${HaasInputMethodService.visible} result=$result")
        return result
    }

    private fun syncVisibility() {
        if (!active) return
        if (quickWord != null && !isDictationUnlocked()) quickWord?.dismiss()
        if (!shouldShow()) {
            clearPress()
            if (state != State.Idle) {
                session.cancel()
                main.removeCallbacks(reset)
                state = State.Idle
                window.root.keepScreenOn = false
                pill.idle()
            }
            window.root.animate().cancel()
            window.setVisible(false)
            return
        }
        val undo = (state as? State.Success)?.undo
        if (undo != null && !undo.owner.owns(undo.stamp)) {
            clearPress()
            change(State.Idle)
            return
        }
        val destination = when (val now = state) {
            is State.Recording -> now.destination
            is State.Processing -> now.destination
            else -> null
        }
        (destination as? Destination.Editable)?.target?.let {
            if (!it.owner.owns(it.stamp)) it.anchor = null
        }
        window.sync(window.keyboardVisible)
        val wasHidden = !window.root.isVisible
        Log.d("HaasDiag", "FloatingVoiceService.syncVisibility: lastKnownPkg=$lastKnownPkg root.isVisible=${window.root.isVisible} active=$active state=$state")
        if (!window.root.isVisible) {
            window.setVisible(true)
            window.root.animate().cancel()
            window.root.scaleX = .94f
            window.root.scaleY = .94f
            window.root.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
            Log.d("HaasDiag", "FloatingVoiceService.syncVisibility: setVisible(true) (wasHidden=$wasHidden)")
        } else {
            Log.d("HaasDiag", "FloatingVoiceService.syncVisibility: root already visible, calling update to re-dock")
            window.forceUpdate()
        }
    }

    private fun change(to: State, duration: Long = 0L) {
        if (!active) return
        main.removeCallbacks(reset)
        state = to
        window.root.keepScreenOn = to is State.Recording || to is State.Processing || to is State.Writing
        when (to) {
            State.Idle -> pill.idle()
            is State.Recording -> pill.record()
            is State.Processing -> pill.busy(true)
            is State.Writing -> pill.busy(false)
            is State.Success -> pill.inserted()
            is State.Copy -> pill.offerCopy()
            is State.Feedback -> pill.feedback(to.text)
        }
        if (duration > 0) main.postDelayed(reset, duration)
        if (to == State.Idle) syncVisibility()
    }

    private fun notice(text: String) = change(State.Feedback(text), 1600)

    private fun begin(): Boolean {
        pressedAt = SystemClock.elapsedRealtime()
        firstFrameMs = -1L
        lastLatency = null
        if (!active || !shouldShow()) return false
        if (!HaasEngine.isLoaded && HaasEngine.findModelFile(this) == null) {
            notice("アプリでモデルを準備")
            return false
        }
        val destination = HaasAccessibilityService.instance?.takeIf { directAllowed }?.destination() ?: Destination.Missing
        if (destination is Destination.Blocked) {
            syncVisibility()
            return false
        }
        if (!session.start()) return false
        change(State.Recording(destination))
        if (destination is Destination.Editable) {
            destination.target.owner.capture(destination.target) {
                active && when (val now = state) {
                    is State.Recording -> now.destination === destination
                    is State.Processing -> now.destination === destination
                    else -> false
                }
            }
        }
        return true
    }

    private fun cancel() {
        session.cancel()
        change(State.Idle)
    }

    private fun deliver(raw: String) {
        if (!active || !shouldShow()) return syncVisibility()
        val stoppedAtLocal = stoppedAt
        val recognitionMs = SystemClock.elapsedRealtime() - stoppedAtLocal
        val destination = (state as? State.Processing)?.destination ?: return
        val text = VoiceText.format(this, raw).let { formatted ->
            if (voicePrefs.getBoolean(VoiceText.FLOATING_FILLER_REMOVAL, false)) {
                FillerFilter.apply(this, formatted)
            } else {
                formatted
            }
        }
        if (text.isBlank()) return notice("聞き取れませんでした")

        // Log target resolution info for debugging
        lastKnownPkg = getCurrentActivePackage()
        val isTermuxX11 = lastKnownPkg == "com.termux.x11"
        val directTarget = (destination as? Destination.Editable)?.target
        Log.d("HaasDiag", "FloatingVoiceService.deliver: lastKnownPkg=$lastKnownPkg isTermuxX11=$isTermuxX11 target=${directTarget?.javaClass?.simpleName ?: "null"}")

        // Termux:X11 path: clipboard/paste regardless of target (fallback to copy state on paste failure)
        if (isTermuxX11) {
            // Always copy to clipboard for Termux:X11 (regardless of paste mode)
            val clipCopied = VoiceText.copy(this, text)
            Log.d("HaasDiag", "FloatingVoiceService.deliver: Termux:X11 clipCopied=$clipCopied")
            // Attempt clipboard paste + commitText/keyEvent fallback (regardless of target)
            val pasteResult = triggerAutoPasteResult(text)
            // If paste succeeded, show success state (no undo available for paste path)
            if (pasteResult == "pasted") {
                val totalMs = SystemClock.elapsedRealtime() - stoppedAtLocal
                lastLatency = "ready_ms=$firstFrameMs recognition_ms=$recognitionMs confirmed_ms=$totalMs"
                pill.haptic()
                notice("入力しました")
            } else {
                // Paste failed — copy to clipboard as fallback (clipboard offer state)
                Log.d("HaasDiag", "FloatingVoiceService.deliver: Termux:X11 paste failed ($pasteResult), showing copy state")
                change(State.Copy(text), 15_000)
            }
            return
        }

        // Normal apps: use IME commitText (ACTION_SET_TEXT) as primary path,
        // no clipboard operations (clipboard_only is the default and preferred mode).
        if (directTarget == null) {
            Log.d("HaasDiag", "FloatingVoiceService.deliver: target=null, showing copy state (no fallback)")
            change(State.Copy(text), 10_000)
            return
        }
        val pending = State.Writing()
        change(pending)
        directTarget.owner.insert(directTarget, text, { active && state === pending }) { result ->
            if (state !== pending || !active) return@insert
            when (result) {
                WriteResult.NotWritten -> {
                    Log.d("HaasDiag", "FloatingVoiceService.deliver: IME commit failed (NotWritten) — no clipboard fallback (normal app)")
                    change(State.Copy(text), 10_000)
                }
                WriteResult.Unconfirmed -> notice("入力欄を確認してください")
                is WriteResult.Inserted -> {
                    val totalMs = SystemClock.elapsedRealtime() - stoppedAtLocal
                    lastLatency = "ready_ms=$firstFrameMs recognition_ms=$recognitionMs confirmed_ms=$totalMs"
                    pill.haptic()
                    if (result.undo != null) change(State.Success(result.undo), 3200) else notice("入力しました")
                }
            }
        }
    }

    /** Auto-store text to clipboard on inference completion (default ON, clipboard_only mode).
     *  Runs on main thread immediately after complete(): before cleaning up. */
    private fun autoClipText(text: String) {
        val mode = voicePrefs.getString(VoiceText.FLOATING_AUTO_PASTE_MODE, "clipboard_only")
        if (mode != "clipboard_only" && mode != "clipboard_and_paste") return
        val ok = VoiceText.copy(this, text)
        Log.d("HaasDiag", "FloatingVoiceService.autoClipText: text=\"$text\" mode=$mode autoClipped=$ok")
    }

    /**
     * Trigger auto-paste after auto-clipboard storage.
     * Mode settings (FLOATING_AUTO_PASTE_MODE):
     *   - clipboard_only (default): only store to clipboard (no paste)
     *   - clipboard_and_paste: copy + attempt paste via AccessibilityService
     * Links to DIRECT_INPUT toggle: ON → clipboard_and_paste, OFF → clipboard_only.
     * Termux:X11 special handling: even in clipboard_only mode, com.termux.x11 is always attempted.
     * Logs: mode, pasteTargetPkg, pasteAttempted, pasteResult, pasteError.
     */
    private fun triggerAutoPaste(text: String) {
        val mode = voicePrefs.getString(VoiceText.FLOATING_AUTO_PASTE_MODE, "clipboard_only")
        val pasteTargetPkg = getCurrentActivePackage()
        val isTermuxX11 = pasteTargetPkg == "com.termux.x11"
        val pasteAttempted = (mode != "clipboard_only" || isTermuxX11) && pasteTargetPkg != null
        var pasteResult: String? = null
        var pasteError: String? = null
        var fallbackMethod: String? = null
        var fallbackResult: String? = null

        if (pasteAttempted) {
            try {
                val acService = HaasAccessibilityService.instance
                if (acService != null && acService.editing) {
                    val standardResult = trySendPasteViaAccessibility(acService)
                    if (standardResult == "pasted" && !isTermuxX11) {
                        // Non-Termux:X11: paste succeeded, skip fallback
                        pasteResult = standardResult
                    } else {
                        // Non-Termux:X11 failure or Termux:X11 (always try commitText regardless of standard result)
                        if (isTermuxX11) {
                            fallbackMethod = "commitTextViaRawLive"
                            fallbackResult = trySendTermuxX11CommitTextFallback(acService, text)
                        } else {
                            pasteResult = standardResult
                        }
                    }
                    // If fallback was tried, record its result
                    if (fallbackMethod != null) {
                        if (fallbackResult == "pasted") {
                            pasteResult = "pasted"
                        } else {
                            pasteError = "${fallbackMethod}_failed"
                        }
                    }
                } else {
                    pasteResult = "no_editing_target"
                }
            } catch (e: RuntimeException) {
                pasteError = e.message ?: "paste_exception"
                pasteResult = "failed"
            }
        }

        Log.d("HaasDiag", "FloatingVoiceService.triggerAutoPaste: mode=$mode pasteTargetPkg=$pasteTargetPkg pasteAttempted=$pasteAttempted pasteResult=$pasteResult pasteError=$pasteError fallbackMethod=$fallbackMethod fallbackResult=$fallbackResult")
    }

    /** Returns the paste result from auto-paste (pasted, failed, etc.). */
    private fun triggerAutoPasteResult(text: String): String {
        val mode = voicePrefs.getString(VoiceText.FLOATING_AUTO_PASTE_MODE, "clipboard_only")
        val pasteTargetPkg = getCurrentActivePackage()
        val isTermuxX11 = pasteTargetPkg == "com.termux.x11"
        val pasteAttempted = (mode != "clipboard_only" || isTermuxX11) && pasteTargetPkg != null
        var pasteResult: String? = null

        if (pasteAttempted) {
            try {
                val acService = HaasAccessibilityService.instance
                if (acService != null && acService.editing) {
                    val standardResult = trySendPasteViaAccessibility(acService)
                    if (standardResult == "pasted" && !isTermuxX11) {
                        pasteResult = standardResult
                    } else {
                        if (isTermuxX11) {
                            val fallbackResult = trySendTermuxX11CommitTextFallback(acService, text)
                            if (fallbackResult == "pasted") {
                                pasteResult = "pasted"
                            } else {
                                pasteResult = "commitTextViaRawLive_failed"
                            }
                        } else {
                            pasteResult = standardResult
                        }
                    }
                } else {
                    pasteResult = "no_editing_target"
                }
            } catch (_: RuntimeException) {
                pasteResult = "failed"
            }
        }
        return pasteResult ?: "not_attempted"
    }

    /** Send paste via AccessibilityService.
     * First tries session-based connection. If that fails (e.g. session mismatch,
     * canRead failure), falls back to live IME connection (bypassing canRead)
     * and then to Termux:X11 commitText fallback.
     * Logs detailed reason: session_mismatch, not_unlocked, cannot_read, no_input_method,
     * input_not_started, no_editor_info, package_not_accepted, no_connection, or ok. */
    private fun trySendPasteViaAccessibility(acService: HaasAccessibilityService): String {
        // Step 1: try session-based connection (existing path)
        val sessionInput = acService.editor.stamp.session.let { session ->
            try { acService.connection(session) } catch (_: Exception) { null }
        }
        if (sessionInput != null) {
            return try {
                sessionInput.performContextMenuAction(android.R.id.paste)
                "pasted"
            } catch (_: RuntimeException) {
                "paste_failed"
            }
        }

        // Step 2: session-based failed — get detailed reason and try fallback
        val (bypassConn, reason) = if (Build.VERSION.SDK_INT >= 33) {
            try { acService.liveConnectionWithBypassCanRead() } catch (_: Exception) { (null to "exception") }
        } else {
            (null to "sdk_too_low")
        }

        Log.d("HaasDiag", "FloatingVoiceService.trySendPasteViaAccessibility: reason=$reason sessionFailed=true")

        return if (bypassConn != null) {
            // Try performContextMenuAction first, then commitText for Termux:X11
            val pasteOk = try {
                bypassConn.performContextMenuAction(android.R.id.paste)
                true
            } catch (_: RuntimeException) {
                false
            }
            if (pasteOk) {
                "pasted"
            } else {
                // For Termux:X11, try commitText as fallback
                Log.d("HaasDiag", "FloatingVoiceService.trySendPasteViaAccessibility: pasteActionFailed, trying commitText fallback for Termux:X11")
                trySendTermuxX11CommitTextFallback(acService, "")
            }
        } else {
            "no_connection"
        }
    }

    /**
     * Termux:X11 commitText fallback: uses HaasAccessibilityService.commitTextViaRawLive
     * and sendPasteKeyEvent to insert text via multiple fallback methods.
     * Returns: "pasted" on success, or the reason for failure.
     */
    private fun trySendTermuxX11CommitTextFallback(acService: HaasAccessibilityService, text: String): String {
        // Method 1: direct commitText via raw live connection
        val (commitOk, commitReason) = if (Build.VERSION.SDK_INT >= 33) {
            try { acService.commitTextViaRawLive(text) } catch (_: Exception) { (false to "exception") }
        } else {
            (false to "sdk_too_low")
        }
        Log.d("HaasDiag", "FloatingVoiceService.trySendTermuxX11CommitTextFallback: method=commitTextViaRawLive result=$commitOk reason=$commitReason")
        if (commitOk) return "pasted"

        // Method 2: send paste key event (KEYCODE_PASTE / Ctrl+Shift+V)
        val (keyOk, keyMethod) = if (Build.VERSION.SDK_INT >= 33) {
            try { acService.sendPasteKeyEvent() } catch (_: Exception) { (false to "exception") }
        } else {
            (false to "sdk_too_low")
        }
        Log.d("HaasDiag", "FloatingVoiceService.trySendTermuxX11CommitTextFallback: method=keyEvent result=$keyOk methodUsed=$keyMethod")
        return if (keyOk) "pasted" else "keyEvent_failed"
    }

    /**
     * Termux:X11 fallback: bypass session-based connection.
     * Sets text to clipboard, then gets InputConnection via reflection
     * from InputMethod (declared in AccessibilityService) and pastes.
     * Returns: "pasted", "no_connection", "clip_copy_failed", or "paste_failed".
     */
    private fun trySendTermuxX11FallbackPaste(acService: HaasAccessibilityService, text: String): String {
        // Step 1: copy to clipboard
        val clipCopied = VoiceText.copy(this, text)
        if (!clipCopied) return "clip_copy_failed"

        // Step 2: get InputConnection via reflection (getCurrentConnection is API 33+)
        val conn = if (Build.VERSION.SDK_INT >= 33) {
            try {
                val inputMethodField = acService::class.java.superclass.getDeclaredField("inputMethod").apply {
                    isAccessible = true
                }
                val inputMethodObj = inputMethodField.get(acService)
                if (inputMethodObj != null) {
                    val getCurrentConnMethod = inputMethodObj::class.java.getMethod("getCurrentConnection")
                    getCurrentConnMethod.invoke(inputMethodObj) as? android.view.inputmethod.InputConnection
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

        return if (conn != null) {
            try {
                val pasteMethod = conn::class.java.getMethod("performContextMenuAction", Int::class.java)
                pasteMethod.invoke(conn, android.R.id.paste)
                "pasted"
            } catch (_: RuntimeException) {
                "paste_failed"
            }
        } else {
            "no_connection"
        }
    }

    /** Get the currently active input package name (for paste target). */
    private fun getCurrentActivePackage(): String? {
        val acService = HaasAccessibilityService.instance ?: return null
        return try {
            acService.editor.packageName
        } catch (_: Exception) {
            null
        }
    }

    private fun undo(success: State.Success) {
        val pending = State.Writing()
        change(pending)
        success.undo.owner.undo(success.undo, { active && state === pending }) { ok ->
            if (state === pending && active) notice(if (ok) "元に戻しました" else "入力欄が変わりました")
        }
    }

    private fun primaryAction() {
        if (!shouldShow()) return syncVisibility()
        when (val now = state) {
            is State.Recording -> session.finish()
            is State.Processing, is State.Writing -> Unit
            is State.Copy -> notice(if (VoiceText.copy(this, now.text)) "コピーしました" else "コピーできません")
            else -> begin()
        }
    }

    private fun canStartPress() = active && window.root.isShown &&
        (state == State.Idle || state is State.Feedback || state is State.Success)

    private fun clearPress() {
        if (!press.tracking) return
        pill.primary.removeCallbacks(hold)
        pill.primary.alpha = 1f
        if (press.up(0, true) == MicPress.Action.DOCK) window.dock()
    }

    private fun addWord() {
        window.restoreDock()
        val themed = ContextThemeWrapper(this, R.style.Theme_Haas)
        val dialog = WordEditor(themed) {
            Toast.makeText(this, "単語を登録しました", Toast.LENGTH_SHORT).show()
        }.create(quick = true)
        dialog.setOnDismissListener {
            if (quickWord === dialog) {
                quickWord = null
                if (active) refresh()
            }
        }
        try {
            dialog.show()
        } catch (_: WindowManager.BadTokenException) {
            return notice("登録画面を開けません")
        } catch (_: SecurityException) {
            return notice("重ねて表示の許可を確認")
        }
        quickWord = dialog
        pill.haptic()
        syncVisibility()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindGesture() {
        val density = resources.displayMetrics.density
        press = MicPress(ViewConfiguration.get(this).scaledTouchSlop.toFloat(), density * 58, density)
        var downX = 0f
        var downY = 0f
        pill.primary.setOnClickListener { primaryAction() }
        pill.secondary.setOnClickListener {
            val now = state
            if (now is State.Success) undo(now) else cancel()
        }
        pill.label.setOnClickListener {
            when (state) {
                is State.Copy -> primaryAction()
                is State.Feedback, is State.Success -> change(State.Idle)
                else -> Unit
            }
        }
        pill.primary.setOnTouchListener { button, event ->
            val elapsed = event.eventTime - event.downTime
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!canStartPress()) return@setOnTouchListener false
                    downX = event.rawX
                    downY = event.rawY
                    press.down()
                    button.alpha = .74f
                    button.requestUnbufferedDispatch(event)
                    button.removeCallbacks(hold)
                    val remaining = event.downTime + MicPress.HOLD_MS - SystemClock.uptimeMillis()
                    button.postOnAnimationDelayed(hold, remaining.coerceAtLeast(0L))
                    return@setOnTouchListener true
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (!press.tracking) return@setOnTouchListener false
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    for (i in 0 until event.historySize) {
                        press.trackDragSample(dx + event.getHistoricalX(i) - event.x, dy + event.getHistoricalY(i) - event.y)
                    }
                    when (press.move(dx, dy)) {
                        MicPress.Action.DRAG -> {
                            button.removeCallbacks(hold)
                            pill.primary.alpha = 1f
                            window.drag(dx.toInt(), dy.toInt())
                            if (state is State.Feedback || state is State.Success) change(State.Idle)
                        }
                        MicPress.Action.CANCEL_HINT -> {
                            pill.haptic()
                            pill.slideHint(true)
                        }
                        MicPress.Action.RECORD_HINT -> pill.slideHint(false)
                        else -> Unit
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> Unit
                else -> return@setOnTouchListener press.tracking
            }
            if (!press.tracking || event.actionMasked == MotionEvent.ACTION_MOVE) return@setOnTouchListener press.tracking
            button.removeCallbacks(hold)
            pill.primary.alpha = 1f
            when (press.up(elapsed, event.actionMasked != MotionEvent.ACTION_UP)) {
                MicPress.Action.DOCK -> window.dock()
                MicPress.Action.ADD_WORD -> if (canStartPress() && shouldShow()) addWord() else window.restoreDock()
                MicPress.Action.HANDS_FREE -> if (canStartPress()) begin()
                MicPress.Action.CANCEL -> if (state is State.Recording) cancel()
                MicPress.Action.COMMIT -> if (state is State.Recording) session.finish()
                else -> Unit
            }
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun showResumeNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val resume = PendingIntent.getForegroundService(
            this, 3, Intent(this, FloatingVoiceService::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(PAUSED_NOTIFICATION, NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Haas Voice · フロートを一時停止中")
            .setContentText("タップで再開できます。録音は始まりません。")
            .setSilent(true)
            .setContentIntent(resume)
            .addAction(0, "再開", resume)
            .addAction(0, "アプリを開く", open)
            .build())
    }

    private fun startNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "フロートマイク", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getService(
            this, 2, Intent(this, FloatingVoiceService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FloatingVoiceService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Haas Voice")
            .setContentText("フロートマイク有効 · 一時停止すると録音も取り消します")
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "一時停止", pause)
            .addAction(0, "終了", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION, notification)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (active) {
            if (press.tracking && state is State.Recording) cancel()
            clearPress()
            syncVisibility()
        }
    }

    override fun onDestroy() {
        quickWord?.dismiss()
        quickWord = null
        main.removeCallbacksAndMessages(null)
        if (::pill.isInitialized) pill.primary.removeCallbacks(hold)
        if (active) {
            active = false
            voicePrefs.unregisterOnSharedPreferenceChangeListener(preferencesChanged)
            HaasAccessibilityService.listeners.remove(refresh)
            HaasInputMethodService.onVisibilityChanged = null
            unregisterReceiver(screenReceiver)
            session.cancel()
            state = State.Idle
        }
        if (::window.isInitialized) window.remove()
        isRunning = false
        if (pauseRequested) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            showResumeNotification()
        }
        onRunningChanged?.invoke()
        super.onDestroy()
    }
}
