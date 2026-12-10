package com.airswipe.engine

import kotlin.math.hypot

/**
 * Recognises hand poses from MediaPipe's 21 hand landmarks.
 * Points must be "isotropic": x multiplied by the image aspect ratio so that distances are true.
 * Uses distance ratios, so it works at any hand size and most in-plane rotations.
 *
 * Landmarks: 0 wrist; thumb 1-4; index 5-8; middle 9-12; ring 13-16; pinky 17-20 (MCP, PIP, DIP, TIP).
 */
object PoseClassifier {
    const val PINCH_ON = 0.28f
    const val PINCH_OFF = 0.42f

    fun d(a: P, b: P) = hypot(a.x - b.x, a.y - b.y)

    /** Palm size: wrist to middle-finger knuckle. */
    fun palm(l: List<P>) = d(l[0], l[9]).coerceAtLeast(1e-5f)

    /** A finger is extended when its tip is clearly farther from the wrist than its middle joint. */
    fun extended(l: List<P>, tip: Int, pip: Int) = d(l[0], l[tip]) > d(l[0], l[pip]) * 1.08f

    fun pinchRatio(l: List<P>) = d(l[4], l[8]) / palm(l)

    /** Index tip is away from the palm (true for a pinch, false for a fist where the tip is curled in). */
    fun indexOut(l: List<P>) = d(l[0], l[8]) / palm(l) > 1.0f

    /** Pinch with hysteresis: harder to start than to keep, so it doesn't flicker. */
    fun isPinch(l: List<P>, wasPinched: Boolean): Boolean {
        val limit = if (wasPinched) PINCH_OFF else PINCH_ON
        return pinchRatio(l) < limit && indexOut(l)
    }

    fun thumbsUp(l: List<P>): Boolean {
        val pm = palm(l)
        val tip = l[4]
        // thumb points upward: tip above IP joint, IP above MCP
        if (!(tip.y < l[3].y && l[3].y < l[2].y)) return false
        // thumb tip is clearly the highest point of the hand
        for (i in l.indices) {
            if (i == 3 || i == 4) continue
            if (l[i].y - tip.y < 0.3f * pm) return false
        }
        return true
    }

    fun classify(l: List<P>): Pose {
        if (l.size < 21) return Pose.NONE
        if (isPinch(l, false)) return Pose.PINCH
        val idx = extended(l, 8, 6)
        val mid = extended(l, 12, 10)
        val ring = extended(l, 16, 14)
        val pinky = extended(l, 20, 18)
        return when {
            idx && mid && ring && pinky -> Pose.OPEN_PALM
            !idx && !mid && !ring && !pinky -> if (thumbsUp(l)) Pose.THUMBS_UP else Pose.FIST
            idx && mid && !ring && !pinky -> Pose.PEACE
            idx && !mid && !ring && !pinky -> Pose.POINT
            else -> Pose.OTHER
        }
    }
}
