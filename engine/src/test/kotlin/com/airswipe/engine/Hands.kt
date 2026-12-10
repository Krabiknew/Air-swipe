package com.airswipe.engine

import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds fake MediaPipe landmarks for tests. Works in a hand-local frame (palm facing the camera,
 * fingers up, units of palm length), bends fingers toward the camera, then projects to 2D,
 * rotates, scales and places the hand in the camera image.
 */
object Hands {
    enum class F { STRAIGHT, CURLED, HALF }
    enum class T { TUCKED, OUT, UP }

    private class V(val x: Float, val y: Float, val z: Float)

    // knuckle (MCP) positions and segment lengths for index, middle, ring, pinky
    private val mcp = listOf(V(-0.30f, 0.95f, 0f), V(-0.05f, 1.0f, 0f), V(0.18f, 0.95f, 0f), V(0.38f, 0.85f, 0f))
    private val seg = listOf(floatArrayOf(.45f, .27f, .22f), floatArrayOf(.50f, .30f, .23f),
        floatArrayOf(.45f, .28f, .22f), floatArrayOf(.35f, .20f, .18f))
    private val fan = floatArrayOf(-0.12f, 0f, 0.1f, 0.2f) // fingers spread slightly

    private fun bends(f: F) = when (f) {
        F.STRAIGHT -> floatArrayOf(0f, 5f, 5f)
        F.CURLED -> floatArrayOf(90f, 180f, 240f)
        F.HALF -> floatArrayOf(40f, 90f, 130f)
    }

    /**
     * @param fingers index, middle, ring, pinky
     * @param angleDeg rotation in the image plane (counter-clockwise, 0 = fingers up)
     * @param thumbTarget if set, the thumb tip is placed here in hand-local 2D (for pinches)
     */
    fun make(
        fingers: List<F>, thumb: T = T.TUCKED, cx: Float = 0.5f, cy: Float = 0.62f,
        scale: Float = 0.16f, angleDeg: Float = 0f, aspect: Float = 0.75f,
        thumbTarget: Pair<Float, Float>? = null, thumbImageUp: Boolean = false,
    ): List<P> {
        val pts = MutableList(21) { V(0f, 0f, 0f) }
        // thumb CMC and MCP
        pts[1] = V(-0.25f, 0.2f, 0f)
        pts[2] = V(-0.48f, 0.42f, 0f)
        for (i in 0 until 4) {
            val b = bends(fingers[i])
            var p = mcp[i]
            pts[5 + i * 4] = p
            var ang = 0f
            for (s in 0 until 3) {
                ang += if (s == 0) b[0] else b[s] - b[s - 1]
                val r = Math.toRadians(ang.toDouble())
                val len = seg[i][s]
                p = V(p.x + fan[i] * len * cos(r).toFloat(), p.y + len * cos(r).toFloat(), p.z + len * sin(r).toFloat())
                pts[6 + i * 4 + s] = p
            }
        }
        // thumb IP and tip
        val m = pts[2]
        when {
            thumbTarget != null -> {
                val (tx, ty) = thumbTarget
                pts[4] = V(tx, ty, 0.2f)
                pts[3] = V((m.x + tx) / 2 - 0.08f, (m.y + ty) / 2, 0.1f)
            }
            thumb == T.OUT -> { pts[3] = V(m.x - 0.2f, m.y + 0.22f, 0f); pts[4] = V(m.x - 0.36f, m.y + 0.42f, 0f) }
            thumb == T.UP -> { pts[3] = V(m.x, m.y + 0.3f, 0f); pts[4] = V(m.x, m.y + 0.58f, 0f) }
            else -> { pts[3] = V(m.x + 0.18f, m.y + 0.12f, 0.2f); pts[4] = V(m.x + 0.38f, m.y + 0.22f, 0.25f) }
        }
        val a = Math.toRadians(angleDeg.toDouble())
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        val out = pts.mapIndexed { idx, v ->
            var x = v.x * ca - v.y * sa
            var y = v.x * sa + v.y * ca
            if (thumbImageUp && (idx == 3 || idx == 4)) {
                // thumbs up: thumb points straight up in the image whatever the hand rotation
                val mm = pts[2]
                val mx = mm.x * ca - mm.y * sa
                val my = mm.x * sa + mm.y * ca
                x = mx
                y = my + if (idx == 3) 0.3f else 0.58f
            }
            // image: x scaled back by aspect (so isotropic distances work), y down
            P(cx + x * scale / aspect, cy - y * scale)
        }
        return out
    }

    fun open(cx: Float = 0.5f, cy: Float = 0.62f, angle: Float = 0f, scale: Float = 0.16f) =
        make(List(4) { F.STRAIGHT }, T.OUT, cx, cy, scale, angle)

    fun fist(cx: Float = 0.5f, cy: Float = 0.62f, angle: Float = 0f, scale: Float = 0.16f) =
        make(List(4) { F.CURLED }, T.TUCKED, cx, cy, scale, angle)

    fun point(cx: Float = 0.5f, cy: Float = 0.62f, angle: Float = 0f, scale: Float = 0.16f) =
        make(listOf(F.STRAIGHT, F.CURLED, F.CURLED, F.CURLED), T.TUCKED, cx, cy, scale, angle)

    fun peace(cx: Float = 0.5f, cy: Float = 0.62f, angle: Float = 0f, scale: Float = 0.16f) =
        make(listOf(F.STRAIGHT, F.STRAIGHT, F.CURLED, F.CURLED), T.TUCKED, cx, cy, scale, angle)

    /** Fist turned sideways with the thumb pointing up, the usual way people do it. */
    fun thumbsUp(cx: Float = 0.5f, cy: Float = 0.62f, angle: Float = -90f, scale: Float = 0.16f) =
        make(List(4) { F.CURLED }, T.UP, cx, cy, scale, angle, thumbImageUp = true)

    /** Index half bent and touching the thumb; other fingers up (an "OK" sign) or curled. */
    fun pinch(cx: Float = 0.5f, cy: Float = 0.62f, othersUp: Boolean = true, angle: Float = 0f, scale: Float = 0.16f): List<P> {
        val o = if (othersUp) F.STRAIGHT else F.CURLED
        val base = make(listOf(F.HALF, o, o, o), T.TUCKED, cx, cy, scale, 0f)
        // index tip in local coords: undo the image transform
        val tip = base[8]
        val lx = (tip.x - cx) * 0.75f / scale
        val ly = (cy - tip.y) / scale
        return make(listOf(F.HALF, o, o, o), T.TUCKED, cx, cy, scale, angle, thumbTarget = (lx - 0.04f) to (ly - 0.03f))
    }

    /** Thumb and index apart but the same shape otherwise: the "pinch released" state. */
    fun pinchOpen(cx: Float = 0.5f, cy: Float = 0.62f, scale: Float = 0.16f): List<P> {
        val base = make(listOf(F.HALF, F.STRAIGHT, F.STRAIGHT, F.STRAIGHT), T.TUCKED, cx, cy, scale)
        val tip = base[8]
        val lx = (tip.x - cx) * 0.75f / scale
        val ly = (cy - tip.y) / scale
        return make(listOf(F.HALF, F.STRAIGHT, F.STRAIGHT, F.STRAIGHT), T.TUCKED, cx, cy, scale,
            thumbTarget = (lx - 0.25f) to (ly - 0.55f))
    }
}
