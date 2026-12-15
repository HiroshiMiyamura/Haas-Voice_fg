package com.studioyebisu.haasandroid

import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewAnimationUtils
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.isVisible
import java.util.Locale

internal class VoicePill(private val root: View) {
    val primary = root.findViewById<ImageButton>(R.id.pillPrimary)
    val secondary = root.findViewById<ImageButton>(R.id.pillSecondary)
    val label = root.findViewById<TextView>(R.id.statusGroup)
    private val live = root.findViewById<View>(R.id.pillLive)
    private val dot = root.findViewById<View>(R.id.pillRecordingDot)
    private val wave = root.findViewById<VoiceWaveView>(R.id.pillWave)
    private val timer = root.findViewById<TextView>(R.id.pillTimer)
    private val progress = root.findViewById<View>(R.id.pillProgress)
    private var seconds = -1
    private var recording = false
    private var reveal: android.animation.Animator? = null

    fun haptic() {
        if (root.context.voicePrefs.getBoolean(VoiceText.HAPTICS, true)) {
            primary.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    fun level(power: Float, time: Float) {
        if (time > 0f) dot.alpha = 1f
        wave.pushLevel(power)
        val second = time.toInt()
        if (second != seconds) {
            seconds = second
            timer.text = String.format(Locale.ROOT, "%d:%02d", second / 60, second % 60)
        }
    }

    private fun render(message: String? = null, action: Int? = null, description: String? = null) {
        reveal?.cancel()
        recording = false
        root.setBackgroundResource(if (message == null) R.drawable.bg_pill_idle else R.drawable.bg_pill_done)
        primary.setBackgroundColor(Color.TRANSPARENT)
        primary.isVisible = true
        primary.setImageResource(R.drawable.ic_signal)
        primary.clearColorFilter()
        primary.contentDescription = root.context.getString(R.string.float_mic)
        label.text = message
        label.isVisible = message != null
        label.setTextColor(0xFFF6F7FB.toInt())
        secondary.isVisible = action != null
        if (action != null) {
            secondary.setImageResource(action)
            secondary.contentDescription = description
        }
        live.isVisible = false
        progress.isVisible = false
    }

    fun idle() = render()

    fun record() {
        render(action = R.drawable.ic_close, description = "音声入力をキャンセル")
        root.setBackgroundResource(R.drawable.bg_pill_recording)
        recording = true
        primary.setImageResource(R.drawable.ic_confirm)
        primary.contentDescription = "確定して入力"
        primary.setBackgroundResource(R.drawable.bg_pill_action)
        primary.setColorFilter(0xFF10221F.toInt())
        wave.reset()
        dot.alpha = .2f
        seconds = -1
        level(0f, 0f)
        live.isVisible = true
        root.postOnAnimation {
            if (recording && root.isAttachedToWindow && root.width > root.height * 2) {
                val cx = primary.left + primary.width / 2
                reveal = ViewAnimationUtils.createCircularReveal(
                    root, cx, root.height / 2, root.height * .62f, root.width.toFloat(),
                ).apply {
                    duration = 145L
                    start()
                }
            }
        }
    }

    fun slideHint(cancel: Boolean) {
        live.isVisible = !cancel
        label.isVisible = cancel
        label.text = if (cancel) "離して取り消す" else ""
        primary.setBackgroundResource(if (cancel) R.drawable.bg_record else R.drawable.bg_pill_action)
        primary.setImageResource(if (cancel) R.drawable.ic_close else R.drawable.ic_confirm)
    }

    fun busy(cancellable: Boolean) {
        if (cancellable) render("変換中", R.drawable.ic_close, "変換をキャンセル")
        else render("入力中")
        progress.isVisible = true
        primary.isVisible = false
    }

    fun inserted() {
        render("入力しました", R.drawable.ic_undo, "直前の入力を戻す")
        label.setTextColor(0xFF72F0CA.toInt())
    }

    fun offerCopy() {
        render("コピーする", R.drawable.ic_close, "破棄")
        primary.setImageResource(R.drawable.ic_copy)
        primary.contentDescription = "認識結果をコピー"
        label.setTextColor(0xFF72F0CA.toInt())
    }

    fun feedback(text: String) = render(text)
}
