package com.studioyebisu.haasandroid

import android.util.Log

internal data class ImeTarget<T : Any>(
    val sessionId: Long,
    val editor: T,
    val inputType: Int,
    val imeOptions: Int,
)

internal class ImeActiveDictation<T : Any>(val target: ImeTarget<T>) {
    var anchor: ImeEditorSnapshot? = null
    var processing = false
    var pendingText: String? = null
}

internal data class ImeVoiceUndo<T : Any>(
    val target: ImeTarget<T>,
    val expected: ImeEditorSnapshot,
    val before: ImeEditorSnapshot,
)

internal data class ImePress<T : Any>(
    val pointerId: Int,
    val dictation: ImeActiveDictation<T>?,
    val wasRecording: Boolean,
)

internal sealed interface ImeCommitAction<out T : Any> {
    data object Ignore : ImeCommitAction<Nothing>
    data object Deferred : ImeCommitAction<Nothing>
    data object EditorChanged : ImeCommitAction<Nothing>
    data class Ready<T : Any>(
        val target: ImeTarget<T>,
        val anchor: ImeEditorSnapshot,
        val raw: String,
    ) : ImeCommitAction<T>
}

internal class ImeDictationState<T : Any> {
    var sessionId: Long = 0L
        private set
    var viewActive: Boolean = false
        private set
    var screenInteractive: Boolean = true
        private set
    var deviceLocked: Boolean = false
        private set
    var selectionStart: Int = -1
        private set
    var selectionEnd: Int = -1
        private set
    var active: ImeActiveDictation<T>? = null
        private set
    var undo: ImeVoiceUndo<T>? = null
        private set
    var press: ImePress<T>? = null
        private set
    var lastKnownEditor: T? = null
        internal set(value) {
            if (value == null) {
                val trace = Thread.currentThread().stackTrace.dropWhile { it.className.contains("ImeDictationState") }.firstOrNull()
                Log.d("HaasDiag", "ImeDictationState.lastKnownEditor: CLEARED by ${trace?.className}.${trace?.methodName}:${trace?.lineNumber}")
            }
            Log.d("HaasDiag", "ImeDictationState.lastKnownEditor: hash=${System.identityHashCode(value)}")
        }
    var originalEditorInfo: Any? = null
        private set

    val isUnlocked: Boolean
        get() = screenInteractive && !deviceLocked

    val isVisible: Boolean
        get() = viewActive && isUnlocked

    val hasRetainedText: Boolean
        get() = active?.anchor != null || active?.pendingText != null || undo != null

    fun createTarget(
        editor: T?,
        inputType: Int,
        imeOptions: Int,
        inputViewShown: Boolean = true,
    ): ImeTarget<T>? {
        if (editor == null || !isVisible || !inputViewShown) return null
        if (!allowsImeDictation(inputType, imeOptions)) return null
        return ImeTarget(sessionId, editor, inputType, imeOptions)
    }

    fun isCurrent(
        target: ImeTarget<T>,
        sameEditor: Boolean,
        inputViewShown: Boolean = true,
    ): Boolean =
        isVisible && inputViewShown && sameEditor &&
            target.sessionId == sessionId &&
            allowsImeDictation(target.inputType, target.imeOptions)

    fun onStartInput(
        initialSelStart: Int,
        initialSelEnd: Int,
        cancelSession: () -> Unit,
    ) {
        viewActive = false
        selectionStart = initialSelStart
        selectionEnd = initialSelEnd
        reset(cancelSession)
    }

    fun onStartInputView(
        initialSelStart: Int,
        initialSelEnd: Int,
        interactive: Boolean,
        locked: Boolean,
        cancelSession: () -> Unit,
    ) {
        viewActive = true
        screenInteractive = interactive
        deviceLocked = locked
        selectionStart = initialSelStart
        selectionEnd = initialSelEnd
        reset(cancelSession)
    }

    fun onLeaveInput(cancelSession: () -> Unit) {
        viewActive = false
        selectionStart = -1
        selectionEnd = -1
        reset(cancelSession)
    }

    fun onScreenOff(cancelSession: () -> Unit) {
        screenInteractive = false
        reset(cancelSession)
    }

    fun onDeviceStateChanged(
        interactive: Boolean,
        locked: Boolean,
        cancelSession: () -> Unit,
    ) {
        screenInteractive = interactive
        deviceLocked = locked
        if (!isUnlocked) reset(cancelSession)
    }

    fun reset(cancelSession: () -> Unit) {
        sessionId++
        undo = null
        lastKnownEditor = null
        // originalEditorInfo persists as a fallback for commitVoice
        cancelDictation(cancelSession)
    }

    fun cancelDictation(cancelSession: () -> Unit): Boolean {
        press = null
        lastKnownEditor = null
        // originalEditorInfo persists as a fallback for commitVoice
        val wasActive = active != null
        active = null
        if (wasActive) cancelSession()
        return wasActive
    }

    fun startDictation(
        target: ImeTarget<T>,
        sameEditor: Boolean,
        inputViewShown: Boolean = true,
        startSession: () -> Boolean,
    ): ImeActiveDictation<T>? {
        if (!isCurrent(target, sameEditor, inputViewShown)) return null
        val recording = ImeActiveDictation(target)
        active = recording
        lastKnownEditor = target.editor
        originalEditorInfo = target.editor
        if (!startSession()) {
            if (active === recording) active = null
            return null
        }
        return recording
    }

    fun captureAnchor(
        recording: ImeActiveDictation<T>,
        sameEditor: Boolean,
        inputViewShown: Boolean = true,
        readSnapshot: () -> ImeEditorSnapshot?,
        cancelSession: () -> Unit,
    ): Boolean {
        if (active !== recording) return true
        val anchor = if (isCurrent(recording.target, sameEditor, inputViewShown)) readSnapshot() else null
        if (anchor == null) {
            cancelDictation(cancelSession)
            return false
        }
        recording.anchor = anchor
        return true
    }

    fun markProcessing(): Boolean {
        val recording = active ?: return false
        recording.processing = true
        return true
    }

    fun onError() {
        press = null
        active = null
    }

    fun setPress(pointerId: Int, dictation: ImeActiveDictation<T>?, wasRecording: Boolean) {
        press = ImePress(pointerId, dictation, wasRecording)
    }

    fun clearPress(): ImePress<T>? {
        val released = press
        press = null
        return released
    }

    fun onSelectionUpdated(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        cancelSession: () -> Unit,
    ): Boolean {
        selectionStart = newSelStart
        selectionEnd = newSelEnd
        val start = minOf(newSelStart, newSelEnd)
        val end = maxOf(newSelStart, newSelEnd)
        var cancelled = false
        active?.let { recording ->
            val anchor = recording.anchor
            val targetStart = anchor?.start ?: minOf(oldSelStart, oldSelEnd)
            val targetEnd = anchor?.end ?: maxOf(oldSelStart, oldSelEnd)
            if (targetStart >= 0 && (targetStart != start || targetEnd != end)) {
                cancelDictation(cancelSession)
                cancelled = true
            }
        }
        val expected = undo?.expected
        if (expected != null && (expected.start != start || expected.end != end)) {
            undo = null
        }
        return cancelled
    }

    fun beginCommit(
        raw: String,
        sameEditor: Boolean,
        inputViewShown: Boolean = true,
        cancelSession: () -> Unit,
    ): ImeCommitAction<T> {
        val recording = active ?: return ImeCommitAction.Ignore
        if (!isCurrent(recording.target, sameEditor, inputViewShown)) {
            cancelDictation(cancelSession)
            return ImeCommitAction.EditorChanged
        }
        if (press?.dictation === recording) {
            recording.pendingText = raw
            return ImeCommitAction.Deferred
        }
        active = null
        val anchor = recording.anchor ?: return ImeCommitAction.EditorChanged
        return ImeCommitAction.Ready(recording.target, anchor, raw)
    }

    fun recordUndo(target: ImeTarget<T>, anchor: ImeEditorSnapshot, committedText: String) {
        undo = null
        if (committedText.length !in 1..DirectEditor.MAX_SELECTION ||
            anchor.start > Int.MAX_VALUE - committedText.length ||
            !isCurrent(target, sameEditor = true)
        ) return
        val expected = anchor.afterCommit(committedText)
        selectionStart = expected.start
        selectionEnd = expected.end
        undo = ImeVoiceUndo(target, expected, anchor)
    }

    fun clearUndo() {
        undo = null
    }

    fun takeUndo(cancelSession: () -> Unit): ImeVoiceUndo<T>? {
        val last = undo ?: return null
        undo = null
        cancelDictation(cancelSession)
        return last
    }
}
