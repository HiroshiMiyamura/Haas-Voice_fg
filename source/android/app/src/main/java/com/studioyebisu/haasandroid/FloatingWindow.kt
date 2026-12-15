package com.studioyebisu.haasandroid

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal class VoicePillLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val origin = IntArray(2)
    var adjustedPresses = 0
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN || scaleX != 1f || scaleY != 1f) {
            return super.dispatchTouchEvent(event)
        }
        getLocationOnScreen(origin)
        val x = event.rawX - origin[0]
        val y = event.rawY - origin[1]
        if (x < 0 || x >= width || y < 0 || y >= height) return false
        if (x == event.x && y == event.y) return super.dispatchTouchEvent(event)
        adjustedPresses++
        val down = MotionEvent.obtain(event)
        return try {
            down.setLocation(x, y)
            super.dispatchTouchEvent(down)
        } finally {
            down.recycle()
        }
    }
}

internal class FloatingWindow(private val context: Context) {
    private val manager = context.getSystemService(WindowManager::class.java)
    val root = (LayoutInflater.from(context)
        .inflate(R.layout.overlay_floating_pill, android.widget.FrameLayout(context), false) as VoicePillLayout)
        .apply { clipToOutline = true }
    private val prefs = context.voicePrefs
    private var right = prefs.getBoolean("right", true)
    private var fraction = prefs.getFloat("height", .84f)
    private var safe = Rect()
    private var editing = false
    private var dragging = false
    private var baseX = 0
    private var baseY = 0
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        title = "Haas Voice"
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
    }

    private fun dp(n: Int) = (context.resources.displayMetrics.density * n).roundToInt()
    private val diameter get() = dp(54)
    private fun dockGravity(atRight: Boolean) = Gravity.TOP or Gravity.getAbsoluteGravity(
        if (atRight) Gravity.END else Gravity.START, View.LAYOUT_DIRECTION_LTR,
    )

    private fun bounds(): Rect {
        val dm = context.resources.displayMetrics
        val area = if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            Rect(insets.left, insets.top, metrics.bounds.width() - insets.right, metrics.bounds.height() - insets.bottom)
        } else {
            Rect(0, dp(28), dm.widthPixels, dm.heightPixels)
        }
        if (editing && Build.VERSION.SDK_INT >= 30) {
            val height = manager.currentWindowMetrics.bounds.height()
            val inset = root.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
            val keyboard = if (inset > 0) height - inset else (height * .60f).roundToInt()
            if (keyboard >= area.top + diameter + dp(18)) area.bottom = minOf(area.bottom, keyboard)
        }
        area.inset(dp(9), dp(9))
        area.bottom = maxOf(area.top + diameter, area.bottom)
        area.right = maxOf(area.left + diameter, area.right)
        return area
    }

    fun attach() {
        root.visibility = View.GONE
        sync(false, force = true)
        root.setOnApplyWindowInsetsListener { view, insets ->
            view.post { if (view.isAttachedToWindow) sync(editing) }
            insets
        }
        manager.addView(root, params)
    }

    fun sync(editing: Boolean, force: Boolean = false) {
        if (dragging) return
        this.editing = editing
        val current = bounds()
        if (!force && current == safe) return
        safe = current
        root.layoutDirection = if (right) View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
        params.gravity = dockGravity(right)
        params.x = if (right) {
            val width = if (Build.VERSION.SDK_INT >= 30) manager.currentWindowMetrics.bounds.width()
                else context.resources.displayMetrics.widthPixels
            width - safe.right
        } else safe.left
        params.y = safe.top + ((safe.height() - diameter) * fraction.coerceIn(0f, 1f)).roundToInt()
        update()
    }

    fun drag(dx: Int, dy: Int) {
        if (!dragging) {
            dragging = true
            baseX = if (right) safe.right - diameter else safe.left
            baseY = params.y
            params.gravity = dockGravity(false)
        }
        params.x = (baseX + dx).coerceIn(safe.left, safe.right - diameter)
        params.y = (baseY + dy).coerceIn(safe.top, safe.bottom - diameter)
        update()
    }

    fun dock() {
        if (!dragging) return
        dragging = false
        right = params.x + diameter / 2 >= safe.centerX()
        fraction = ((params.y - safe.top).toFloat() / (safe.height() - diameter).coerceAtLeast(1))
            .coerceIn(0f, 1f)
        prefs.edit().putBoolean("right", right).putFloat("height", fraction).apply()
        sync(editing, force = true)
    }

    private fun update() {
        if (root.isAttachedToWindow) manager.updateViewLayout(root, params)
    }

    fun remove() {
        if (root.isAttachedToWindow) manager.removeViewImmediate(root)
    }
}
