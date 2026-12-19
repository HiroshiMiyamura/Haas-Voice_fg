package com.studioyebisu.haasandroid

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class HaasInputMethodService : InputMethodService() {
    companion object {
        const val ACTION_TOGGLE_DICTATION = "com.studioyebisu.haasandroid.TOGGLE_DICTATION"
        internal var visible = false
            private set(value) {
                if (field == value) return
                field = value
                onVisibilityChanged?.invoke()
            }
        internal var onVisibilityChanged: (() -> Unit)? = null
    }

    private data class EditorRef(val info: EditorInfo, val connection: InputConnection)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val state = ImeDictationState<EditorRef>()
    private val emojiState = ImeEmojiPaletteState()
    private val emojiTabViews = mutableMapOf<ImeEmojiCategoryId, TextView>()
    private val buttonAccessibility = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }
    private var renderedEmojiCategory: ImeEmojiCategoryId? = null
    private var renderedEmojiColumns: Int = 0
    private var renderedEmojiLandscape: Boolean? = null
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                clearPendingAnchor()
                emojiState.close()
                state.onScreenOff {
                    Log.d("HaasDiag", "onScreenOff: cancel active=${state.active != null}")
                    session.cancel()
                }
                syncVisible()
                inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
                render()
            } else {
                syncDeviceState()
            }
        }
    }
    private val dictationToggleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != HaasInputMethodService.ACTION_TOGGLE_DICTATION) return
            Log.d("HaasDiag", "dictationToggleReceiver: state.active=${state.active != null} session.isActive=${session.isActive} processing=${state.active?.processing} canInteract=${canInteract()} isVirtualDisplay=${isVirtualDisplayEnvironment()} inputType=${currentInputEditorInfo?.inputType} originalEditorInfo=${state.originalEditorInfo != null}")
            if (state.active != null || session.isActive) {
                Log.d("HaasDiag", "dictationToggleReceiver: finish state.active=${state.active != null} session.isActive=${session.isActive} originalEditorInfo=${state.originalEditorInfo != null}")
                session.finish()
            } else if (state.active?.processing == true) {
                Log.d("HaasDiag", "dictationToggleReceiver: recording was processing, keeping for commitVoice")
            } else {
                Log.d("HaasDiag", "dictationToggleReceiver: noActive state.active=${state.active != null} session.isActive=${session.isActive} originalEditorInfo=${state.originalEditorInfo != null}")
            }
        }
    }
    private var dictationToggleReceiverRegistered = false

    private val session by lazy(LazyThreadSafetyMode.NONE) {
        DictationSession(
            this,
            onLevel = { level, _ ->
                if (state.active?.processing == false) {
                    inputView?.findViewById<VoiceWaveView>(R.id.imeWaveView)?.pushLevel(level)
                }
            },
            onProcessing = {
                if (state.markProcessing()) render()
            },
            onResult = ::commitVoice,
            onError = { message ->
                clearPendingAnchor()
                state.onError()
                if (isDictationUnlocked()) {
                    inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
                    render(statusMessage = message)
                } else syncDeviceState()
            },
            deviceUnlocked = { isVirtualDisplayEnvironment() || isDictationUnlocked() },
        )
    }

    private var inputView: View? = null
    private var pendingAnchorTask: Runnable? = null
    private var screenReceiverRegistered = false

    override fun onCreate() {
        super.onCreate()
        syncDeviceState()
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenReceiverRegistered = true
        ContextCompat.registerReceiver(
            this,
            dictationToggleReceiver,
            IntentFilter(HaasInputMethodService.ACTION_TOGGLE_DICTATION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        dictationToggleReceiverRegistered = true
    }

    @SuppressLint("InflateParams")
    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.ime_voice_view, null)
        inputView = view
        emojiTabViews.clear()
        renderedEmojiCategory = null
        renderedEmojiColumns = 0
        renderedEmojiLandscape = null
        val side = view.paddingLeft
        val bottom = view.paddingBottom
        val navigationTarget = (48 * resources.displayMetrics.density + 0.5f).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(view) { root, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout())
            val reserve = if (Build.VERSION.SDK_INT >= 33 && safe.bottom > 0) {
                maxOf(navigationTarget, safe.bottom)
            } else safe.bottom
            root.setPadding(side + safe.left, root.paddingTop, side + safe.right, bottom + reserve)
            insets
        }
        view.findViewById<VoiceWaveView>(R.id.imeWaveView).setBarColor(Color.rgb(114, 240, 202))

        val mic = view.findViewById<View>(R.id.imeMicBtn)
        val micColors = ColorStateList(
            arrayOf(
                intArrayOf(-android.R.attr.state_enabled),
                intArrayOf(android.R.attr.state_activated),
                intArrayOf(),
            ),
            intArrayOf(Color.rgb(163, 168, 174), Color.rgb(163, 168, 174), Color.rgb(17, 43, 36)),
        )
        view.findViewById<ImageView>(R.id.imeMicIcon).imageTintList = micColors
        view.findViewById<TextView>(R.id.imeMicLabel).setTextColor(micColors)
        val keyColors = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(Color.rgb(119, 124, 132), Color.rgb(241, 242, 244)),
        )
        for (
            id in intArrayOf(
                R.id.imeEmojiBtn,
                R.id.imeUndoBtn,
                R.id.imeSelectBtn,
                R.id.imeBackspaceBtn,
                R.id.imeEnterBtn,
                R.id.imeEmojiBackspaceBtn,
            )
        ) {
            view.findViewById<ImageView>(id).imageTintList = keyColors
        }
        view.findViewById<ImageView>(R.id.imeEmojiToggleOffBtn).imageTintList =
            ColorStateList.valueOf(Color.rgb(114, 240, 202))
        view.findViewById<ImageView>(R.id.imeEmojiVoiceIcon).imageTintList =
            ColorStateList.valueOf(Color.rgb(17, 43, 36))
        mic.accessibilityDelegate = buttonAccessibility
        view.findViewById<View>(R.id.imeEmojiVoiceBtn).accessibilityDelegate = buttonAccessibility
        mic.setOnClickListener {
            val recording = state.active
            when {
                recording == null -> startDictation()
                !recording.processing -> {
                    Log.d("HaasDiag", "uiMicFinish: processing=${recording.processing} active=${state.active != null}")
                    session.finish()
                }
            }
        }
        mic.setOnTouchListener(::onMicTouch)

        view.findViewById<View>(R.id.imeCancelBtn).setOnClickListener {
            if (state.active != null) {
                Log.d("HaasDiag", "uiCancel: active=${state.active != null} processing=${state.active?.processing}")
                cancelDictation(R.string.ime_status_cancelled)
            } else {
                requestHideSelf(0)
            }
        }
        view.findViewById<View>(R.id.imeUndoBtn).setOnClickListener { undoVoice() }
        view.findViewById<View>(R.id.imeSwitchBtn).setOnClickListener {
            resetInput()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !switchToPreviousInputMethod()) {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            }
        }
        view.findViewById<View>(R.id.imeSelectBtn).setOnClickListener {
            edit { it.performContextMenuAction(android.R.id.selectAll) }
        }
        view.findViewById<View>(R.id.imeCommaBtn).setOnClickListener {
            edit { it.commitText(getString(R.string.ime_key_comma), 1) }
        }
        view.findViewById<View>(R.id.imePeriodBtn).setOnClickListener {
            edit { it.commitText(getString(R.string.ime_key_period), 1) }
        }
        view.findViewById<View>(R.id.imeEnterBtn).setOnClickListener {
            if (allowsNewline(currentInputEditorInfo)) edit { it.commitText("\n", 1) }
        }
        view.findViewById<View>(R.id.imeEmojiBtn).setOnClickListener {
            val canEdit = state.active == null && currentTarget() != null
            emojiState.toggle(canEdit)
            render()
        }
        view.findViewById<View>(R.id.imeEmojiToggleOffBtn).setOnClickListener {
            if (emojiState.close()) render()
        }
        view.findViewById<View>(R.id.imeEmojiVoiceBtn).setOnClickListener {
            if (emojiState.close()) render()
        }
        view.findViewById<View>(R.id.imeEmojiBackspaceBtn).setOnClickListener {
            deleteBackward()
        }
        view.findViewById<View>(R.id.imeEmojiHideBtn).setOnClickListener {
            emojiState.close()
            render()
            requestHideSelf(0)
        }
        view.findViewById<View>(R.id.imeBackspaceBtn).setOnClickListener {
            deleteBackward()
        }
        setupEmojiPalette(view)
        render()
        return view
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        // Don't clear recording when returning to the original app (Termux:X11)
        val originalPkg = (state.originalEditorInfo as? EditorRef)?.info?.packageName
        val curPkg = info?.packageName
        Log.d("HaasDiag", "onStartInput: curPkg=$curPkg originalPkg=$originalPkg matching=${curPkg == originalPkg}")
        if (curPkg != originalPkg) {
            clearPendingAnchor()
            emojiState.close()
            state.onStartInput(info?.initialSelStart ?: -1, info?.initialSelEnd ?: -1) {
                Log.d("HaasDiag", "onStartInput: cancel active=${state.active != null}")
                session.cancel()
            }
        } else {
            Log.d("HaasDiag", "onStartInput: matching editor, keeping recording for commit")
        }
        syncVisible()
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        render()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val originalPkg = (state.originalEditorInfo as? EditorRef)?.info?.packageName
        val curPkg = info?.packageName
        Log.d("HaasDiag", "onStartInputView: curPkg=$curPkg originalPkg=$originalPkg matching=${curPkg == originalPkg}")
        if (curPkg != originalPkg) {
            clearPendingAnchor()
            emojiState.close()
            state.onStartInputView(
                info?.initialSelStart ?: -1,
                info?.initialSelEnd ?: -1,
                isScreenInteractive(),
                isKeyguardLocked(),
            ) { session.cancel() }
        } else {
            Log.d("HaasDiag", "onStartInputView: matching editor, keeping recording for commit")
            emojiState.close()
        }
        syncVisible()
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        render()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        leaveInput()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        leaveInput()
        super.onFinishInput()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        syncDeviceState()
    }

    override fun onWindowHidden() {
        leaveInput()
        super.onWindowHidden()
    }

    override fun onUnbindInput() {
        leaveInput()
        super.onUnbindInput()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    override fun onDestroy() {
        if (dictationToggleReceiverRegistered) {
            dictationToggleReceiverRegistered = false
            unregisterReceiver(dictationToggleReceiver)
        }
        if (screenReceiverRegistered) {
            screenReceiverRegistered = false
            unregisterReceiver(screenReceiver)
        }
        leaveInput()
        mainHandler.removeCallbacksAndMessages(null)
        emojiTabViews.clear()
        renderedEmojiCategory = null
        renderedEmojiColumns = 0
        renderedEmojiLandscape = null
        inputView = null
        super.onDestroy()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd,
        )
        val cancelled = state.onSelectionUpdated(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd,
        ) { session.cancel() }
        if (cancelled) {
            clearPendingAnchor()
            inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
            render(R.string.ime_status_editor_changed)
        } else if (state.undo == null) {
            inputView?.findViewById<View>(R.id.imeUndoBtn)?.isEnabled = false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun onMicTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val recording = state.active
                if (view.isClickable) {
                    if (recording != null && voicePrefs.getBoolean(VoiceText.HAPTICS, true)) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    view.isPressed = true
                    if (recording == null) view.performClick()
                    state.setPress(event.getPointerId(0), state.active, recording != null)
                }
            }
            MotionEvent.ACTION_UP -> {
                val released = state.clearPress()
                view.isPressed = false
                val recording = state.active
                if (recording != null && released != null && released.dictation === recording) {
                    val pending = recording.pendingText
                    if (pending != null) {
                        commitVoice(pending)
                    } else if (!recording.processing &&
                        (released.wasRecording || event.eventTime - event.downTime >= MicPress.HOLD_MS)
                    ) {
                        view.performClick()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                val pressed = state.press
                if (event.actionMasked == MotionEvent.ACTION_CANCEL ||
                    pressed?.pointerId == event.getPointerId(event.actionIndex)
                ) {
                    state.clearPress()
                    view.isPressed = false
                    if (pressed?.dictation != null && pressed.dictation === state.active) {
                        cancelDictation(R.string.ime_status_cancelled)
                    }
                }
            }
        }
        return true
    }

    private fun startDictation() {
        val target = currentTarget()
        if (target == null) {
            Log.d("HaasDiag", "startDictation: currentTarget() null — isLiveUnlocked=${isLiveUnlocked()} connection=${currentInputConnection != null} inputType=${currentInputEditorInfo?.inputType} isInteractive=${isScreenInteractive()} keyguardLocked=${isKeyguardLocked()}")
            return
        }
        Log.d("HaasDiag", "startDictation: target active=${state.active != null} inputViewShown=$isInputViewShown")
        emojiState.close()
        // Store editor reference before startDictation so it survives even when recording is null
        Log.d("HaasDiag", "commitVoice: storing editor hash=${System.identityHashCode(target.editor)} package=${target.editor.info.packageName}")
        state.lastKnownEditor = target.editor
        val recording = state.startDictation(
            target,
            sameEditor = sameEditor(target.editor),
            inputViewShown = isInputViewShown,
            startSession = { session.start() },
        ) ?: run {
            Log.d("HaasDiag", "startDictation: state.startDictation returned null — sameEditor=${sameEditor(target.editor)} isCurrent=${state.isCurrent(target, sameEditor(target.editor), isInputViewShown)}")
            if (session.rollback()) {
                Log.d("HaasDiag", "startDictation: rolled back zombie state")
            }
            return
        }
        val started = session.start()
        Log.d("HaasDiag", "startDictation: start()=$started")
        render()

        clearPendingAnchor()
        val task = Runnable {
            pendingAnchorTask = null
            val inputType = target.editor.info.inputType
            val connAlive = target.editor.connection != null && currentInputConnection != null
            val isVirtualDisplay = isVirtualDisplayEnvironment() && inputType == 0
            val ok = try {
                state.captureAnchor(
                    recording,
                    sameEditor = sameEditor(target.editor) && isLiveUnlocked(),
                    inputViewShown = isInputViewShown,
                    readSnapshot = { snapshot(target.editor.connection) },
                    cancelSession = { if (!isVirtualDisplay) session.cancel() },
                )
            } catch (e: Exception) {
                false
            }
            Log.d("HaasDiag", "captureAnchor: ok=$ok type=$inputType conn=$connAlive isVirtualDisplay=$isVirtualDisplay")
            inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
            val recordingEditor = recording?.target?.editor
            if (ok) {
                render()
            } else if (isVirtualDisplay) {
                Log.d("HaasDiag", "captureAnchor: virtual display inputType==0, storing editor for commit fallback")
                render()
            } else if (state.lastKnownEditor == null && recordingEditor != null) {
                Log.d("HaasDiag", "captureAnchor: editor cleared by UI, storing recording.editor hash=${System.identityHashCode(recordingEditor)} package=${recordingEditor.info.packageName}")
                state.lastKnownEditor = recordingEditor
                render()
            } else {
                render(R.string.ime_status_editor_unavailable)
            }
        }
        pendingAnchorTask = task
        mainHandler.post(task)
    }

    private fun commitVoice(raw: String) {
        val activeTarget = state.active?.target
        val currentConnection = currentInputConnection
        val isInputViewShownAtCommit = isInputViewShown()
        val isLiveUnlockedAtCommit = isLiveUnlocked()
        Log.d("HaasDiag", "commitVoice: raw=\"$raw\" activeTarget=${activeTarget != null} connection=${currentConnection != null} isLiveUnlocked=$isLiveUnlockedAtCommit isInputViewShownAtCommit=$isInputViewShownAtCommit currentPkg=${currentInputEditorInfo?.packageName} inputType=${currentInputEditorInfo?.inputType}")
        val action = state.beginCommit(
            raw,
            sameEditor = activeTarget != null && isCurrent(activeTarget),
            inputViewShown = isInputViewShown,
            cancelSession = { session.cancel() },
        )
        // When action is Ignore but connection exists, try to re-acquire target
        if (action is ImeCommitAction.Ignore && currentConnection != null) {
            Log.d("HaasDiag", "commitVoice: Ignore but connection exists, re-acquiring target")
            val reAcquired = currentTarget()
            Log.d("HaasDiag", "commitVoice: reAcquired=${reAcquired != null} currentConnection=${currentConnection != null}")
            if (reAcquired != null) {
                val conn = reAcquired.editor.connection
                Log.d("HaasDiag", "commitVoice: reAcquired conn=${conn != null}")
                if (conn != null) {
                    commitTextDirectly(conn, raw)
                    return
                }
            }
            // Fallback: use currentInputConnection directly (termux-x11 path)
            if (currentInputEditorInfo != null) {
                // Try: recording editor → lastKnownEditor → originalEditorInfo (persists across clear)
                val originalEditor = activeTarget?.editor
                    ?: (state.lastKnownEditor ?: (state.originalEditorInfo as? EditorRef))
                Log.d("HaasDiag", "commitVoice: read lastKnownEditor hash=${System.identityHashCode(state.lastKnownEditor)} origEditorHash=${System.identityHashCode(activeTarget?.editor)} originalEditorInfo=${state.originalEditorInfo != null}")
                val origPackage = originalEditor?.info?.packageName
                val origFieldId = originalEditor?.info?.fieldId
                val curPackage = currentInputEditorInfo?.packageName
                val curFieldId = currentInputEditorInfo?.fieldId
                val originalFromPersisted = originalEditor == null && state.originalEditorInfo != null
                if (origPackage != curPackage || origFieldId != curFieldId) {
                    val fallbackEditor = state.lastKnownEditor
                    val hasFallback = fallbackEditor != null
                    // When persisted editor info exists but doesn't match current, try current editor if it supports dictation
                    if (originalFromPersisted && allowsDictation(currentInputEditorInfo)) {
                        Log.d("HaasDiag", "commitVoice: persisted origPkg=$origPackage curPkg=$curPackage curField=$curFieldId, trying current editor")
                    } else {
                        Log.d("HaasDiag", "commitVoice: editor mismatch origPkg=$origPackage origField=$origFieldId curPkg=$curPackage curField=$curFieldId hasFallback=$hasFallback origFromPersisted=$originalFromPersisted${if (hasFallback) " fallbackPkg=${fallbackEditor.info.packageName}" else ""}, skipping")
                        return
                    }
                }
                Log.d("HaasDiag", "commitVoice: direct fallback using currentInputConnection")
                commitTextDirectly(currentConnection!!, raw)
                return
            }
        }
        Log.d("HaasDiag", "commitVoice: action=${action::class.simpleName}")
        val ready = when (action) {
            ImeCommitAction.Ignore, ImeCommitAction.Deferred -> {
                Log.d("HaasDiag", "commitVoice: skipping action=$action activeTarget=${activeTarget != null} connection=${currentConnection != null}")
                // Force end session even if commit is skipped
                forceEndSession()
                render(R.string.ime_status_no_voice)
                return
            }
            ImeCommitAction.EditorChanged -> {
                clearPendingAnchor()
                inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
                render(R.string.ime_status_editor_changed)
                Log.d("HaasDiag", "commitVoice: EditorChanged")
                forceEndSession()
                return
            }
            is ImeCommitAction.Ready -> action
        }

        val target = ready.target
        val anchor = ready.anchor
        Log.d("HaasDiag", "commitVoice: Ready target=${target != null} anchor=${anchor != null} isCurrentTarget=${if (target != null) isCurrent(target) else "N/A"}")
        val formatted = VoiceText.format(this, ready.raw)
        val text = if (allowsNewline(target.editor.info)) formatted else formatted.lineSequence().joinToString(" ")
        if (text.isBlank()) {
            Log.d("HaasDiag", "commitVoice: text.isBlank()")
            render(R.string.ime_status_no_voice)
            forceEndSession()
            return
        }

        val connection = target.editor.connection
        if (anchor != null) {
            if (anchor.start > Int.MAX_VALUE - text.length || snapshot(connection) != anchor || !isCurrent(target)) {
                render(R.string.ime_status_editor_changed)
                forceEndSession()
                return
            }
        } else {
            if (currentInputConnection != null) {
                // Try: target.editor → state.lastKnownEditor → state.originalEditorInfo (persists)
                val originalEditor = target.editor
                    ?: (state.lastKnownEditor ?: (state.originalEditorInfo as? EditorRef))
                Log.d("HaasDiag", "commitVoice: no-anchor read lastKnownEditor hash=${System.identityHashCode(state.lastKnownEditor)} originalEditorInfo=${state.originalEditorInfo != null}")
                val origPackage = originalEditor?.info?.packageName
                val origFieldId = originalEditor?.info?.fieldId
                val curPackage = currentInputEditorInfo?.packageName
                val curFieldId = currentInputEditorInfo?.fieldId
                val originalFromPersisted = originalEditor == null && state.originalEditorInfo != null
                if (origPackage != curPackage || origFieldId != curFieldId) {
                    val fallbackEditor = state.lastKnownEditor
                    val hasFallback = fallbackEditor != null
                    // When persisted editor info exists but doesn't match current, try current editor if it supports dictation
                    if (originalFromPersisted && allowsDictation(currentInputEditorInfo)) {
                        Log.d("HaasDiag", "commitVoice: (no-anchor) persisted origPkg=$origPackage curPkg=$curPackage curField=$curFieldId, trying current editor")
                    } else {
                        Log.d("HaasDiag", "commitVoice: editor mismatch (no-anchor) origPkg=$origPackage origField=$origFieldId curPkg=$curPackage curField=$curFieldId hasFallback=$hasFallback origFromPersisted=$originalFromPersisted${if (hasFallback) " fallbackPkg=${fallbackEditor.info.packageName}" else ""}, skipping")
                        forceEndSession()
                        return
                    }
                }
                Log.d("HaasDiag", "commitVoice: no anchor but connection exists, re-acquiring target")
                val reAcquired = currentTarget()
                if (reAcquired != null) {
                    val reAcquiredConnection = reAcquired.editor.connection
                    Log.d("HaasDiag", "commitVoice: reAcquired connection=${reAcquiredConnection != null}")
                    if (reAcquiredConnection != null) {
                        val committed = batchEdit(reAcquiredConnection) {
                            reAcquiredConnection.commitText(text, 1)
                        }
                        Log.d("HaasDiag", "commitVoice: reAcquired committed=$committed")
                        render(R.string.ime_status_inserted)
                        forceEndSession()
                        return
                    }
                }
            }
            if (!isCurrent(target)) {
                render(R.string.ime_status_editor_changed)
                forceEndSession()
                return
            }
        }

        state.clearUndo()
        val committed = batchEdit(connection) {
            connection.finishComposingText() && connection.commitText(text, 1)
        }
        if (!committed) {
            render(R.string.ime_status_insert_failed)
        }
        forceEndSession()
        render(R.string.ime_status_inserted)
    }

    private fun forceEndSession() {
        Log.d("HaasDiag", "forceEndSession: session.end")
        session.finish()
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
    }

    private fun forceEndSessionWithStatus(statusId: Int) {
        forceEndSession()
        render(statusId)
    }

    private fun commitTextDirectly(connection: InputConnection, raw: String) {
        val mainThread = Looper.myLooper() == Looper.getMainLooper()
        val connHash = System.identityHashCode(connection)
        val sameConn = currentInputConnection === connection
        val editorInfo = currentInputEditorInfo
        val inputViewShownAtCommit = isInputViewShown()
        Log.d("HaasDiag", "commitTextDirectly: mainThread=$mainThread hash=$connHash sameConn=$sameConn package=${editorInfo?.packageName} fieldId=${editorInfo?.fieldId} inputType=${editorInfo?.inputType} isInputViewShown=$inputViewShownAtCommit raw=\"$raw\"")

        // Termux:X11 injection mode (flag: VoiceText.TERMUX_X11_INJECT_MODE = "commit" or "clipboard_paste")
        val isTermuxX11 = editorInfo?.packageName == "com.termux.x11"
        val injectMode = if (isTermuxX11) (voicePrefs.getString(VoiceText.TERMUX_X11_INJECT_MODE, null) ?: "clipboard_paste")
            else voicePrefs.getString(VoiceText.TERMUX_X11_INJECT_MODE, null)
        Log.d("HaasDiag", "commitTextDirectly: isTermuxX11=$isTermuxX11 injectMode=$injectMode inputViewShown=$inputViewShownAtCommit")

        if (isTermuxX11 && injectMode != null) {
            when (injectMode) {
                "commit" -> injectByCommit(connection, raw, inputViewShownAtCommit)
                "clipboard_paste" -> injectByClipboardPaste(connection, raw, inputViewShownAtCommit)
                else -> Log.d("HaasDiag", "commitTextDirectly: unknown injectMode=$injectMode, falling through")
            }
            return
        }
        // commit_fallback: direct commit without requestShowSelf (avoids screen sticking)
        if (injectMode == VoiceText.INJECT_COMMIT && !isTermuxX11) {
            val formatted = VoiceText.format(this, raw)
            val text = if (formatted != null && formatted.isNotEmpty()) {
                Log.d("HaasDiag", "commitTextDirectly.commit_fallback: formatted=\"$formatted\"")
                if (allowsNewline(currentInputEditorInfo)) formatted else formatted.lineSequence().joinToString(" ")
            } else {
                raw
            }
            val ok = connection.commitText(text, 1)
            Log.d("HaasDiag", "commitTextDirectly.commit_fallback: commitText=$ok text=\"$text\"")
            render(R.string.ime_status_inserted)
            forceEndSession()
            return
        }
        // When input view is hidden (e.g. Termux:X11 virtual display), show it first
        // so the app renders the committed text immediately
        if (!inputViewShownAtCommit) {
            Log.d("HaasDiag", "commitTextDirectly: input view hidden, requesting show before commit")
            requestShowSelf(0)
        }
        val finishOk = connection.finishComposingText()
        val formatted = VoiceText.format(this, raw)
        val text = if (formatted != null && formatted.isNotEmpty()) {
            Log.d("HaasDiag", "commitTextDirectly: formatted=\"$formatted\"")
            if (allowsNewline(currentInputEditorInfo)) formatted else formatted.lineSequence().joinToString(" ")
        } else {
            Log.d("HaasDiag", "commitTextDirectly: formatted is null/empty")
            raw
        }
        val commitOk = connection.commitText(text, 1)
        Log.d("HaasDiag", "commitTextDirectly: finishComposingText=$finishOk commitText=$commitOk text=\"$text\"")
        render(R.string.ime_status_inserted)
        // When input view was hidden, delay forceEndSession to give onStartInputView time to complete
        if (!inputViewShownAtCommit) {
            mainHandler.postDelayed({ forceEndSession() }, 100)
        } else {
            forceEndSession()
        }
    }

    private fun injectByCommit(connection: InputConnection, raw: String, inputViewShown: Boolean) {
        val formatted = VoiceText.format(this, raw)
        val text = if (formatted != null && formatted.isNotEmpty()) {
            Log.d("HaasDiag", "injectByCommit: formatted=\"$formatted\"")
            if (allowsNewline(currentInputEditorInfo)) formatted else formatted.lineSequence().joinToString(" ")
        } else {
            Log.d("HaasDiag", "injectByCommit: formatted is null/empty")
            raw
        }
        val finishOk = connection.finishComposingText()
        val commitOk = connection.commitText(text, 1)
        Log.d("HaasDiag", "injectByCommit: finishComposingText=$finishOk commitText=$commitOk text=\"$text\" inputViewShown=$inputViewShown")
        render(R.string.ime_status_inserted)
        forceEndSession()
    }

    private fun injectByClipboardPaste(connection: InputConnection, raw: String, inputViewShown: Boolean) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val originalClip = clipboard.primaryClip
        val originalItem = originalClip?.getItemAt(0)?.text

        val formatted = VoiceText.format(this, raw)
        val text = if (formatted != null && formatted.isNotEmpty()) {
            Log.d("HaasDiag", "injectByClipboardPaste: formatted=\"$formatted\"")
            if (allowsNewline(currentInputEditorInfo)) formatted else formatted.lineSequence().joinToString(" ")
        } else {
            Log.d("HaasDiag", "injectByClipboardPaste: formatted is null/empty")
            raw
        }

        // Set voice text to clipboard, paste, then restore original after delay
        // (Termux:X11 reads clipboard asynchronously)
        val clip = ClipData.newPlainText("haas_voice", text)
        clipboard.setPrimaryClip(clip)
        val pasteOk = connection.performContextMenuAction(android.R.id.paste)
        Log.d("HaasDiag", "injectByClipboardPaste: pasteAction=$pasteOk text=\"$text\" inputViewShown=$inputViewShown")
        render(R.string.ime_status_inserted)

        // Restore original clipboard after 500ms delay (non-blocking)
        mainHandler.postDelayed({
            try {
                if (originalItem != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("haas_restored", originalItem))
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("haas_restored", ""))
                }
                Log.d("HaasDiag", "injectByClipboardPaste: clipboard restored (delayed 500ms)")
            } catch (_: Exception) {
                Log.d("HaasDiag", "injectByClipboardPaste: delayed restore failed")
            }
        }, 500)
        forceEndSession()
    }

    private fun undoVoice() {
        clearPendingAnchor()
        val last = state.takeUndo { session.cancel() } ?: return
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        val connection = last.target.editor.connection
        if (!isCurrent(last.target) ||
            snapshot(connection, last.expected.before.length) != last.expected ||
            !isCurrent(last.target)
        ) {
            render(R.string.ime_status_undo_unavailable)
            return
        }

        val deleted = batchEdit(connection) {
            connection.finishComposingText() &&
                connection.setSelection(last.before.start, last.expected.start) &&
                connection.commitText(last.before.selected, 1) &&
                connection.setSelection(last.before.start, last.before.end)
        }
        render(if (deleted) R.string.ime_status_undone else R.string.ime_status_undo_unavailable)
    }

    private inline fun batchEdit(connection: InputConnection, change: () -> Boolean): Boolean = try {
        connection.beginBatchEdit()
        try { change() } finally { connection.endBatchEdit() }
    } catch (_: RuntimeException) {
        false
    }

    private fun snapshot(
        connection: InputConnection,
        beforeLength: Int = ImeEditorSnapshot.CONTEXT_LENGTH,
    ): ImeEditorSnapshot? = try {
        readSnapshot(connection, beforeLength)
    } catch (_: RuntimeException) {
        null
    }

    private fun readSnapshot(
        connection: InputConnection,
        beforeLength: Int = ImeEditorSnapshot.CONTEXT_LENGTH,
    ): ImeEditorSnapshot? {
        val afterLength = ImeEditorSnapshot.CONTEXT_LENGTH
        if (!DirectEditor.validSelection(state.selectionStart, state.selectionEnd)) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val surrounding = connection.getSurroundingText(beforeLength, afterLength, 0)
            if (surrounding != null && surrounding.offset >= 0) {
                return ImeEditorSnapshot.fromText(
                    surrounding.text, surrounding.offset, surrounding.selectionStart,
                    surrounding.selectionEnd, beforeLength,
                )
            }
        }

        val start = minOf(state.selectionStart, state.selectionEnd)
        val end = maxOf(state.selectionStart, state.selectionEnd)
        if (start < 0) return null
        val before = connection.getTextBeforeCursor(beforeLength, 0)
        val selected = if (start < end) connection.getSelectedText(0) else null
        val after = connection.getTextAfterCursor(afterLength, 0)
        return ImeEditorSnapshot.fromBoundedParts(
            state.selectionStart, state.selectionEnd, before, selected, after, beforeLength,
        )
    }

    private fun currentTarget(): ImeTarget<EditorRef>? {
        val liveUnlocked = isLiveUnlocked()
        val hasInfo = currentInputEditorInfo != null
        val hasConnection = currentInputConnection != null
        if (!liveUnlocked) Log.d("HaasDiag", "currentTarget: null isLiveUnlocked=$liveUnlocked")
        if (!hasInfo) Log.d("HaasDiag", "currentTarget: null noEditorInfo")
        if (!hasConnection) Log.d("HaasDiag", "currentTarget: null noConnection")
        if (liveUnlocked && hasInfo && hasConnection) {
            Log.d("HaasDiag", "currentTarget: OK info=${hasInfo} connection=${hasConnection}")
        }
        if (!liveUnlocked) return null
        val info = currentInputEditorInfo ?: return null
        val connection = currentInputConnection ?: return null
        return state.createTarget(
            EditorRef(info, connection),
            info.inputType,
            info.imeOptions,
            inputViewShown = isInputViewShown,
        )
    }

    private fun isCurrent(target: ImeTarget<EditorRef>): Boolean =
        isLiveUnlocked() && state.isCurrent(target, sameEditor(target.editor), isInputViewShown)

    private fun isCurrentTarget(connection: InputConnection?, target: ImeTarget<EditorRef>?): Boolean {
        if (connection == null || target == null) return false
        return isLiveUnlocked() && currentInputConnection === target.editor.connection
    }

    private fun sameEditor(editor: EditorRef): Boolean =
        currentInputEditorInfo === editor.info && currentInputConnection === editor.connection &&
            allowsDictation(editor.info)

    private fun allowsDictation(info: EditorInfo?): Boolean =
        info != null && allowsImeDictation(info.inputType, info.imeOptions)

    private fun allowsNewline(info: EditorInfo?): Boolean =
        info != null && allowsDictation(info) && info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0

    private fun isScreenInteractive(): Boolean {
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive == true
        if (isVirtualDisplayEnvironment() && !interactive) {
            android.util.Log.d("HaasDiag", "isScreenInteractive: false in virtual display, relaxing")
        }
        return interactive || isVirtualDisplayEnvironment()
    }

    private fun isKeyguardLocked(): Boolean {
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
        if (isVirtualDisplayEnvironment() && locked) {
            android.util.Log.d("HaasDiag", "isKeyguardLocked: true in virtual display, relaxing")
        }
        return locked && !isVirtualDisplayEnvironment()
    }

    private fun isVirtualDisplayEnvironment(): Boolean = currentInputEditorInfo?.inputType == 0

    private fun isLiveUnlocked(): Boolean =
        state.isUnlocked && isScreenInteractive() && !isKeyguardLocked()

    private fun canInteract(): Boolean =
        state.viewActive && isInputViewShown && isLiveUnlocked()

    private fun syncVisible() {
        visible = canInteract()
    }

    private fun syncDeviceState() {
        val interactive = isScreenInteractive()
        val locked = isKeyguardLocked()
        if (!interactive || locked) {
            clearPendingAnchor()
            emojiState.close()
        }
        state.onDeviceStateChanged(interactive, locked) {
            Log.d("HaasDiag", "onDeviceStateChanged: cancel active=${state.active != null}")
            session.cancel()
        }
        syncVisible()
        if (!state.isUnlocked) inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        render()
    }

    private fun clearPendingAnchor() {
        pendingAnchorTask?.let(mainHandler::removeCallbacks)
        pendingAnchorTask = null
    }

    private fun edit(action: (InputConnection) -> Unit) {
        val target = currentTarget() ?: return
        state.clearUndo()
        cancelDictation()
        val connection = target.editor.connection
        val mainThread = Looper.myLooper() == Looper.getMainLooper()
        val connHash = System.identityHashCode(connection)
        val sameConn = currentInputConnection === connection
        val info = currentInputEditorInfo
        Log.d("HaasDiag", "edit: mainThread=$mainThread hash=$connHash sameConn=$sameConn package=${info?.packageName} fieldId=${info?.fieldId} inputType=${info?.inputType} imeOptions=${info?.imeOptions}")
        if (isCurrent(target)) action(connection)
    }

    private fun deleteBackward() {
        if (state.active == null && currentTarget() != null) {
            state.clearUndo()
            cancelDictation()
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun commitEmoji(emoji: String) {
        val canEdit = state.active == null && currentTarget() != null
        if (!emojiState.canCommitEmoji(canEdit, emoji)) {
            emojiState.close()
            render()
            return
        }
        edit { it.commitText(emoji, 1) }
    }

    private fun setupEmojiPalette(view: View) {
        val tabBar = view.findViewById<LinearLayout>(R.id.imeEmojiTabs)
        val tabTextColors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Color.rgb(17, 43, 36), Color.rgb(229, 231, 235)),
        )
        val padH = dp(12)
        val gap = dp(6)
        val minTabHeight = dp(40)
        for ((index, category) in ImeEmojiCatalog.categories.withIndex()) {
            val tab = TextView(this).apply {
                text = category.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(tabTextColors)
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(padH, 0, padH, 0)
                minHeight = minTabHeight
                setBackgroundResource(R.drawable.bg_ime_emoji_tab)
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.ime_emoji_category_cd, category.label)
                accessibilityDelegate = buttonAccessibility
                setOnClickListener {
                    if (emojiState.selectCategory(category.id)) {
                        view.findViewById<ScrollView>(R.id.imeEmojiScroll).scrollTo(0, 0)
                        renderEmojiPalette(
                            view,
                            canEdit = state.active == null && currentTarget() != null,
                        )
                    }
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                minTabHeight,
            ).apply {
                if (index > 0) marginStart = gap
            }
            tabBar.addView(tab, params)
            emojiTabViews[category.id] = tab
        }

        val grid = view.findViewById<LinearLayout>(R.id.imeEmojiGrid)
        grid.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft && emojiState.isOpen) {
                val canEdit = state.active == null && currentTarget() != null
                renderEmojiPalette(view, canEdit)
            }
        }
    }

    private fun renderEmojiPalette(view: View, canEdit: Boolean) {
        emojiState.syncAvailability(canEdit)
        val showEmoji = canEdit && emojiState.isOpen
        view.findViewById<View>(R.id.imeVoicePanel).visibility = if (showEmoji) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.imeEmojiPanel).visibility = if (showEmoji) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.imeEmojiBackspaceBtn).isEnabled = canEdit
        if (!showEmoji) return

        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val scroll = view.findViewById<ScrollView>(R.id.imeEmojiScroll)
        val desiredScrollHeight = dp(if (isLandscape) 100 else 152)
        if (scroll.layoutParams.height != desiredScrollHeight) {
            scroll.layoutParams = scroll.layoutParams.apply { height = desiredScrollHeight }
        }

        val selectedId = emojiState.selectedCategoryId
        for ((id, tab) in emojiTabViews) {
            val selected = id == selectedId
            tab.isSelected = selected
            tab.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }

        val grid = view.findViewById<LinearLayout>(R.id.imeEmojiGrid)
        val columns = computeEmojiColumns(grid)
        if (renderedEmojiCategory == selectedId &&
            renderedEmojiColumns == columns &&
            renderedEmojiLandscape == isLandscape
        ) {
            return
        }

        renderedEmojiCategory = selectedId
        renderedEmojiColumns = columns
        renderedEmojiLandscape = isLandscape

        grid.removeAllViews()
        val items = emojiState.selectedCategory.items
        val cellHeight = dp(if (isLandscape) 44 else 46)
        val rowGap = dp(2)
        val rows = (items.size + columns - 1) / columns
        for (rowIndex in 0 until rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (colIndex in 0 until columns) {
                val itemIndex = rowIndex * columns + colIndex
                val cellParams = LinearLayout.LayoutParams(0, cellHeight, 1f)
                if (itemIndex < items.size) {
                    val item = items[itemIndex]
                    val cell = TextView(this).apply {
                        text = item.text
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                        setTextColor(Color.rgb(241, 242, 244))
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setBackgroundResource(R.drawable.bg_ime_emoji_cell)
                        isClickable = true
                        isFocusable = true
                        contentDescription = item.label
                        accessibilityDelegate = buttonAccessibility
                        setOnClickListener { commitEmoji(item.text) }
                    }
                    row.addView(cell, cellParams)
                } else {
                    val spacer = View(this).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    row.addView(spacer, cellParams)
                }
            }
            val rowParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (rowIndex > 0) topMargin = rowGap
            }
            grid.addView(row, rowParams)
        }
    }

    private fun computeEmojiColumns(grid: View): Int {
        val density = resources.displayMetrics.density
        val widthPx = if (grid.width > 0) grid.width else resources.displayMetrics.widthPixels - dp(24)
        val widthDp = (widthPx / density).toInt()
        return emojiGridColumns(widthDp)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun leaveInput() {
        clearPendingAnchor()
        emojiState.close()
        state.onLeaveInput {
            Log.d("HaasDiag", "onLeaveInput: cancel active=${state.active != null}")
            session.cancel()
        }
        syncVisible()
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        render()
    }

    private fun resetInput() {
        clearPendingAnchor()
        emojiState.close()
        state.reset {
            Log.d("HaasDiag", "reset: cancel active=${state.active != null}")
            session.cancel()
        }
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        render()
    }

    private fun cancelDictation(@StringRes statusId: Int? = null) {
        clearPendingAnchor()
        inputView?.findViewById<View>(R.id.imeMicBtn)?.isPressed = false
        state.cancelDictation {
            Log.d("HaasDiag", "cancelDictation: cancel active=${state.active != null}")
            session.cancel()
        }
        render(statusId)
    }

    private fun render(@StringRes statusId: Int? = null, statusMessage: String? = null) {
        val view = inputView ?: return
        val target = currentTarget()
        val recording = state.active
        val available = target != null
        val processing = recording?.processing == true
        view.keepScreenOn = recording != null

        val mic = view.findViewById<View>(R.id.imeMicBtn)
        mic.isEnabled = available
        mic.isClickable = available && !processing
        mic.isActivated = processing
        mic.setBackgroundResource(
            if (recording != null && !processing) R.drawable.bg_ime_mic_recording
            else R.drawable.bg_ime_mic_idle,
        )
        val label = getString(
            when {
                processing -> R.string.ime_mic_processing
                recording != null -> R.string.ime_mic_finish
                else -> R.string.ime_mic_start
            },
        )
        view.findViewById<TextView>(R.id.imeMicLabel).text = label
        mic.contentDescription = label

        val status = statusId ?: when {
            !available -> R.string.ime_status_restricted
            processing -> R.string.ime_status_processing
            recording != null -> R.string.ime_status_recording
            else -> R.string.ime_status_ready
        }
        view.findViewById<TextView>(R.id.imeStatusText).text = statusMessage ?: getString(status)
        view.findViewById<ImageView>(R.id.imeCancelBtn).apply {
            setImageResource(if (recording == null) R.drawable.ic_ime_hide else R.drawable.ic_ime_cancel)
            contentDescription = getString(if (recording == null) R.string.ime_key_hide else R.string.ime_key_cancel)
        }
        val canEdit = available && recording == null
        view.findViewById<View>(R.id.imeEmojiBtn).isEnabled = canEdit
        view.findViewById<View>(R.id.imeUndoBtn).isEnabled = canEdit && state.undo != null
        view.findViewById<View>(R.id.imeSelectBtn).isEnabled = canEdit
        for (key in intArrayOf(R.id.imeCommaBtn, R.id.imePeriodBtn)) {
            view.findViewById<View>(key).apply {
                isEnabled = canEdit
                alpha = if (canEdit) 1f else .45f
            }
        }
        view.findViewById<View>(R.id.imeEnterBtn).isEnabled = canEdit && allowsNewline(target?.editor?.info)
        view.findViewById<View>(R.id.imeBackspaceBtn).isEnabled =
            canEdit
        if (recording == null || processing) view.findViewById<VoiceWaveView>(R.id.imeWaveView).reset()
        renderEmojiPalette(view, canEdit)
    }
}
