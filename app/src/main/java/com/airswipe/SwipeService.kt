package com.airswipe

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Performs the actual on-screen swipes and shows a small status dot. */
class SwipeService : AccessibilityService() {

    companion object {
        @Volatile var instance: SwipeService? = null
        const val OFF = 0
        const val NO_HAND = 1
        const val HAND = 2
        const val SWIPED = 3
    }

    private val main = Handler(Looper.getMainLooper())
    private var dot: View? = null
    private var dotShape: GradientDrawable? = null
    private var lastState = -1

    override fun onServiceConnected() {
        instance = this
        addDot()
        setState(if (CameraService.running) NO_HAND else OFF)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        removeDot()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeDot()
        instance = null
        super.onDestroy()
    }

    fun swipe(dir: String) {
        main.post {
            val m = resources.displayMetrics
            val w = m.widthPixels.toFloat()
            val h = m.heightPixels.toFloat()
            val path = Path()
            when (dir) {
                "left" -> { path.moveTo(w * 0.85f, h * 0.5f); path.lineTo(w * 0.15f, h * 0.5f) }
                "right" -> { path.moveTo(w * 0.15f, h * 0.5f); path.lineTo(w * 0.85f, h * 0.5f) }
                "up" -> { path.moveTo(w * 0.5f, h * 0.75f); path.lineTo(w * 0.5f, h * 0.25f) }
                else -> { path.moveTo(w * 0.5f, h * 0.3f); path.lineTo(w * 0.5f, h * 0.8f) }
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 200))
                .build()
            dispatchGesture(gesture, null, null)
            setState(SWIPED)
            main.postDelayed({ if (lastState == SWIPED) setState(HAND) }, 300)
        }
    }

    /** Colours the dot: hidden when off, grey = no hand, green = hand seen, orange = swiped. */
    fun setState(state: Int) {
        main.post {
            if (state == lastState) return@post
            lastState = state
            val d = dot ?: return@post
            d.visibility = if (state == OFF) View.GONE else View.VISIBLE
            dotShape?.setColor(
                when (state) {
                    HAND -> Color.parseColor("#22C55E")
                    SWIPED -> Color.parseColor("#FF4A1C")
                    else -> Color.parseColor("#9CA3AF")
                }
            )
        }
    }

    private fun addDot() {
        if (dot != null) return
        val size = (18 * resources.displayMetrics.density).toInt()
        val s = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.GRAY)
            setStroke((2 * resources.displayMetrics.density).toInt(), Color.WHITE)
        }
        val v = View(this).apply { background = s; visibility = View.GONE }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (12 * resources.displayMetrics.density).toInt()
            y = (90 * resources.displayMetrics.density).toInt()
        }
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(v, lp)
            dot = v
            dotShape = s
        } catch (_: Exception) { }
    }

    private fun removeDot() {
        val d = dot ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(d) } catch (_: Exception) { }
        dot = null
    }
}
