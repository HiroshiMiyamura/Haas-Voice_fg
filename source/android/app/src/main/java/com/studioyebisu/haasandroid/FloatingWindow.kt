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
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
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

internal class FloatingWindow(private val context: Context, private val onKeyboardChanged: () -> Unit) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private val host = FrameLayout(context).apply {
        minimumWidth = 1
        minimumHeight = 1
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val root = (LayoutInflater.from(context)
        .inflate(R.layout.overlay_floating_pill, host, false) as VoicePillLayout)
        .apply {
            clipToOutline = true
            visibility = View.GONE
        }
    var keyboardVisible = false
        private set
    private var keyboardInset = 0
    private val legacySensor = if (Build.VERSION.SDK_INT < 30) View(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    } else null
    private val legacyFrame = Rect()
    private val legacyLayout = ViewTreeObserver.OnGlobalLayoutListener {
        val sensor = legacySensor ?: return@OnGlobalLayoutListener
        sensor.getWindowVisibleDisplayFrame(legacyFrame)
        val height = context.resources.displayMetrics.heightPixels
        val inset = legacyKeyboardInset(height, legacyFrame.bottom, dp(100))
        updateKeyboard(inset > 0, inset)
    }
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
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        title = "Haas Voice"
        @Suppress("DEPRECATION")
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
    }
    private val hiddenParams = WindowManager.LayoutParams().apply {
        copyFrom(params)
        width = 1
        height = 1
        gravity = Gravity.BOTTOM or Gravity.getAbsoluteGravity(Gravity.END, View.LAYOUT_DIRECTION_LTR)
        y = dp(72)
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        alpha = 0f
    }
    private val reconcileKeyboard = Runnable {
        if (Build.VERSION.SDK_INT >= 30 && host.isAttachedToWindow) {
            val type = WindowInsets.Type.ime()
            val display = manager.currentWindowMetrics.windowInsets
            val visible = display.isVisible(type)
            updateKeyboard(visible, if (visible) display.getInsets(type).bottom else 0)
        }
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
        if (editing) {
            val height = if (Build.VERSION.SDK_INT >= 30) manager.currentWindowMetrics.bounds.height() else dm.heightPixels
            val keyboard = if (keyboardInset > 0) height - keyboardInset else (height * .60f).roundToInt()
            if (keyboard >= area.top + diameter + dp(18)) area.bottom = minOf(area.bottom, keyboard)
        }
        area.inset(dp(9), dp(9))
        area.bottom = maxOf(area.top + diameter, area.bottom)
        area.right = maxOf(area.left + diameter, area.right)
        return area
    }

    fun setVisible(visible: Boolean) {
        if (visible == (root.visibility == View.VISIBLE)) return
        root.visibility = if (visible) View.VISIBLE else View.GONE
        update()
    }

    fun recheckKeyboard() {
        if (Build.VERSION.SDK_INT < 30 || !host.isAttachedToWindow) return
        host.removeCallbacks(reconcileKeyboard)
        host.postDelayed(reconcileKeyboard, 120L)
        host.postDelayed(reconcileKeyboard, 400L)
        host.postDelayed(reconcileKeyboard, 900L)
    }

    fun attach() {
        host.addView(root)
        sync(false, force = true)
        if (Build.VERSION.SDK_INT >= 30) {
            host.setOnApplyWindowInsetsListener { _, insets ->
                reconcileKeyboard.run()
                recheckKeyboard()
                insets
            }
        }
        manager.addView(host, hiddenParams)
        legacySensor?.let { sensor ->
            val sensorParams = WindowManager.LayoutParams().apply {
                copyFrom(hiddenParams)
                title = "Haas Voice IME"
                height = WindowManager.LayoutParams.MATCH_PARENT
                gravity = dockGravity(false)
                y = 0
            }
            sensor.viewTreeObserver.addOnGlobalLayoutListener(legacyLayout)
            manager.addView(sensor, sensorParams)
        }
        recheckKeyboard()
    }

    private fun updateKeyboard(visible: Boolean, inset: Int) {
        if (keyboardVisible == visible && keyboardInset == inset) return
        keyboardVisible = visible
        keyboardInset = inset
        host.post { if (host.isAttachedToWindow) onKeyboardChanged() }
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

    fun restoreDock() {
        dragging = false
        sync(editing, force = true)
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
        if (host.isAttachedToWindow) {
            manager.updateViewLayout(host, if (root.visibility == View.VISIBLE) params else hiddenParams)
        }
    }

    /** Always re-dock the window (for re-display after cover by another app). */
    fun forceUpdate() {
        if (host.isAttachedToWindow) {
            val currentParams = if (root.visibility == View.VISIBLE) params else hiddenParams
            manager.updateViewLayout(host, currentParams)
        }
    }

    fun remove() {
        host.removeCallbacks(reconcileKeyboard)
        legacySensor?.let { sensor ->
            if (sensor.viewTreeObserver.isAlive) {
                sensor.viewTreeObserver.removeOnGlobalLayoutListener(legacyLayout)
            }
            if (sensor.isAttachedToWindow) manager.removeViewImmediate(sensor)
        }
        if (host.isAttachedToWindow) manager.removeViewImmediate(host)
    }
}
