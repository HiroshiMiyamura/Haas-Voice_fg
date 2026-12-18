package com.studioyebisu.haasandroid

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

class VoiceWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF72F0CA.toInt()
        strokeCap = Paint.Cap.ROUND
    }
    private val bars = FloatArray(96)
    private val peaks = FloatArray(bars.size)
    private var count = 15
    private var baseColor = pen.color

    fun setBarColor(color: Int) {
        baseColor = color
        pen.color = color
        invalidate()
    }

    fun pushLevel(level: Float) {
        val power = sqrt(level.coerceIn(0f, 1f))
        peaks.copyInto(peaks, 0, 1, count)
        peaks[count - 1] = power.coerceAtMost(1f)
        postInvalidateOnAnimation()
    }

    fun reset() {
        peaks.fill(0f)
        bars.fill(0f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        count = (w / (4f * resources.displayMetrics.density)).toInt().coerceIn(5, bars.size)
    }

    override fun onDraw(canvas: Canvas) {
        if (BuildConfig.PLAY_STORE) {
            pen.color = if (context.voicePrefs.getBoolean("supporter_theme_enabled", false))
                0xFFFFCF70.toInt() else baseColor
        }
        val step = (width - paddingLeft - paddingRight).toFloat() / count
        val center = (height + paddingTop - paddingBottom) * .5f
        pen.strokeWidth = min(step * .56f, resources.displayMetrics.density * 3)
        val radius = (height - paddingBottom - paddingTop - pen.strokeWidth) * .5f
        var moving = false
        for (i in 0 until count) {
            val delta = peaks[i] - bars[i]
            bars[i] += delta * .42f
            if (abs(delta) > .009f) moving = true
            pen.alpha = 110 + (145f * i / count).toInt()
            val x = paddingLeft + step * (i + .5f)
            val size = radius * bars[i] + .5f
            canvas.drawLine(x, center - size, x, center + size, pen)
        }
        if (moving) postInvalidateOnAnimation()
    }
}
