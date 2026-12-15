package com.studioyebisu.haasandroid

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.exp
import kotlin.math.sin

class SignalBackdrop(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    init {
        setWillNotDraw(false)
        clipToOutline = true
    }

    private val sky = Paint()
    private val glow = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paths = List(30) { Path() }
    private val density = resources.displayMetrics.density

    var running = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0) return
        sky.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF1C2929.toInt(), 0xFF12242C.toInt(), Shader.TileMode.CLAMP)
        glow.shader = RadialGradient(w * .84f, h * .72f, w * .49f, 0x70319786, 0x001D795C, Shader.TileMode.CLAMP)
        line.shader = LinearGradient(
            w * .38f, 0f, w.toFloat(), 0f,
            intArrayOf(0x0042E0AB, 0xFF4FCEB7.toInt(), 0xFF96FFDF.toInt(), 0xFF53CCEE.toInt()),
            floatArrayOf(0f, .44f, .73f, 1f), Shader.TileMode.CLAMP,
        )
        paths.forEachIndexed { index, path ->
            path.reset()
            val shift = index / (paths.size - 1.0)
            for (i in 0..128) {
                val t = i / 128.0
                val x = (.37 + t * .65) * w
                val zone = exp(-14.0 * (t - .70) * (t - .70))
                val crest = sin(9.5 * t - 2.65 + shift * 2.8) * zone
                val y = (.69 + (shift - .5) * .29 - .32 * crest + .055 * sin(11 * t - shift)) * h
                if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        sky.alpha = if (running) 255 else 65
        glow.alpha = if (running) 255 else 55
        canvas.drawPaint(sky)
        canvas.drawPaint(glow)
        paths.forEachIndexed { index, path ->
            line.alpha = if (running) 170 - index * 4 else 43 - index
            line.strokeWidth = density * if (index == 0 || index == 29) 1.1f else .65f
            canvas.drawPath(path, line)
        }
    }
}
