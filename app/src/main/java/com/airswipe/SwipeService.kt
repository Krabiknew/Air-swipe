package com.airswipe

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import com.airswipe.engine.Action
import com.airswipe.engine.Dir

/**
 * The part of Air Swipe that touches the screen for you: performs swipes, taps and the
 * Back/Home buttons, and draws the status pill and the air cursor.
 */
class SwipeService : AccessibilityService() {

    companion object {
        @Volatile var instance: SwipeService? = null
    }

    enum class State { OFF, NO_HAND, HAND, PAUSED }

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var pill: TextView? = null
    private var pillBg: GradientDrawable? = null
    private var cursorView: View? = null
    private var cursorBg: GradientDrawable? = null
    private var cursorLp: WindowManager.LayoutParams? = null
    private var state = State.OFF
    private var stateText = ""
    private var flashText: String? = null
    private var flashUntil = 0L

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WindowManager::class.java)
        addOverlays()
        setState(if (CameraService.running) State.NO_HAND else State.OFF, "")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        for (v in listOf(pill, cursorView)) {
            if (v != null) try { wm?.removeView(v) } catch (_: Exception) { }
        }
        pill = null
        cursorView = null
    }

    // ---------------- actions ----------------

    /** Safe to call from any thread. */
    fun perform(a: Action) {
        main.post { performNow(a) }
    }

    private fun performNow(a: Action) {
        val (w, h) = screenSize()
        fun px(f: Float) = (f * w).coerceIn(1f, w - 2f)
        fun py(f: Float) = (f * h).coerceIn(1f, h - 2f)
        when (a) {
            is Action.Swipe -> {
                val p = Path()
                when (a.dir) {
                    Dir.LEFT -> { p.moveTo(px(.85f), py(.5f)); p.lineTo(px(.15f), py(.5f)) }
                    Dir.RIGHT -> { p.moveTo(px(.15f), py(.5f)); p.lineTo(px(.85f), py(.5f)) }
                    Dir.UP -> { p.moveTo(px(.5f), py(.72f)); p.lineTo(px(.5f), py(.28f)) }
                    Dir.DOWN -> { p.moveTo(px(.5f), py(.28f)); p.lineTo(px(.5f), py(.72f)) }
                }
                gesture(GestureDescription.StrokeDescription(p, 0, 220))
                flash(when (a.dir) { Dir.LEFT -> "← Swipe"; Dir.RIGHT -> "Swipe →"; Dir.UP -> "↑ Swipe"; Dir.DOWN -> "↓ Swipe" })
            }
            is Action.Tap -> {
                gesture(GestureDescription.StrokeDescription(point(px(a.x), py(a.y)), 0, 60))
                flash("Tap")
            }
            is Action.DoubleTap -> {
                val p = point(px(a.x), py(a.y))
                gesture(
                    GestureDescription.StrokeDescription(p, 0, 60),
                    GestureDescription.StrokeDescription(p, 150, 60)
                )
                flash("Double tap")
            }
            is Action.LongPress -> {
                gesture(GestureDescription.StrokeDescription(point(px(a.x), py(a.y)), 0, 800))
                flash("Long press")
            }
            is Action.Drag -> {
                val p = Path()
                p.moveTo(px(a.x1), py(a.y1))
                p.lineTo(px(a.x2), py(a.y2))
                gesture(GestureDescription.StrokeDescription(p, 0, 350))
                flash("Drag")
            }
            Action.Back -> { performGlobalAction(GLOBAL_ACTION_BACK); flash("Back") }
            Action.Home -> { performGlobalAction(GLOBAL_ACTION_HOME); flash("Home") }
            is Action.Paused -> flash(if (a.paused) "Paused" else "Resumed")
            is Action.Cursor -> moveCursor(a, w, h)
        }
    }

    private fun point(x: Float, y: Float) = Path().apply { moveTo(x, y) }

    private fun gesture(vararg strokes: GestureDescription.StrokeDescription) {
        try {
            val b = GestureDescription.Builder()
            for (s in strokes) b.addStroke(s)
            dispatchGesture(b.build(), null, null)
        } catch (_: Exception) { }
    }

    private fun screenSize(): Pair<Float, Float> {
        val w = wm ?: return resources.displayMetrics.let { it.widthPixels.toFloat() to it.heightPixels.toFloat() }
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = w.maximumWindowMetrics.bounds
            b.width().toFloat() to b.height().toFloat()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            w.defaultDisplay.getRealMetrics(m)
            m.widthPixels.toFloat() to m.heightPixels.toFloat()
        }
    }

    // ---------------- status pill ----------------

    fun setState(s: State, text: String) {
        main.post {
            state = s
            stateText = text
            renderPill()
        }
    }

    private fun flash(text: String) {
        flashText = text
        flashUntil = SystemClock.uptimeMillis() + 800
        renderPill()
        main.postDelayed({ renderPill() }, 850)
    }

    private fun renderPill() {
        val p = pill ?: return
        val flashing = flashText != null && SystemClock.uptimeMillis() < flashUntil
        if (state == State.OFF && !flashing) {
            p.visibility = View.GONE
            return
        }
        p.visibility = View.VISIBLE
        val (color, text) = when {
            flashing -> Color.parseColor("#FF4A1C") to flashText!!
            state == State.PAUSED -> Color.parseColor("#2563EB") to "Paused"
            state == State.HAND -> Color.parseColor("#16A34A") to stateText
            else -> Color.parseColor("#6B7280") to stateText
        }
        pillBg?.setColor(color)
        p.text = text
    }

    // ---------------- cursor ----------------

    private fun moveCursor(c: Action.Cursor, w: Float, h: Float) {
        val v = cursorView ?: return
        val lp = cursorLp ?: return
        if (!c.visible) {
            v.visibility = View.GONE
            return
        }
        v.visibility = View.VISIBLE
        cursorBg?.setColor(if (c.pressed) Color.parseColor("#FF4A1C") else Color.parseColor("#55FFFFFF"))
        lp.x = (c.x * w).toInt() - lp.width / 2
        lp.y = (c.y * h).toInt() - lp.height / 2
        try { wm?.updateViewLayout(v, lp) } catch (_: Exception) { }
    }

    fun hideCursor() = main.post { cursorView?.visibility = View.GONE }

    // ---------------- overlay windows ----------------

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun addOverlays() {
        val w = wm ?: return
        if (pill == null) {
            val bg = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.GRAY)
                setStroke(dp(1), Color.WHITE)
            }
            val t = TextView(this).apply {
                background = bg
                setTextColor(Color.WHITE)
                textSize = 13f
                minWidth = dp(18)
                minHeight = dp(18)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                visibility = View.GONE
            }
            val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(12)
                y = dp(90)
            }
            try { w.addView(t, lp); pill = t; pillBg = bg } catch (_: Exception) { }
        }
        if (cursorView == null) {
            val size = dp(30)
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#55FFFFFF"))
                setStroke(dp(3), Color.parseColor("#111111"))
            }
            val v = View(this).apply { background = bg; visibility = View.GONE }
            val lp = overlayParams(size, size).apply { gravity = Gravity.TOP or Gravity.START }
            try { w.addView(v, lp); cursorView = v; cursorBg = bg; cursorLp = lp } catch (_: Exception) { }
        }
    }
}
