package com.studioyebisu.haasandroid

internal fun legacyKeyboardInset(height: Int, visibleBottom: Int, threshold: Int): Int {
    if (visibleBottom <= 0 || visibleBottom >= height) return 0
    return (height - visibleBottom).takeIf { it > threshold } ?: 0
}

internal fun showFloatingMic(
    inputOnly: Boolean,
    keyboardVisible: Boolean,
    directEditor: Boolean?,
    restricted: Boolean,
    unlocked: Boolean,
    voiceKeyboard: Boolean,
): Boolean {
    if (!unlocked || restricted || voiceKeyboard) return false
    if (!inputOnly) return true
    // When inputOnly=true (default), show only when a text field is active
    // (even if no keyboard is visible, e.g. Chrome's search bar)
    return directEditor == true || (keyboardVisible && directEditor != false)
}
