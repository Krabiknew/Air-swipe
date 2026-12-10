package com.airswipe.engine

import kotlin.math.hypot

/**
 * Turns a stream of hand landmarks into phone actions.
 *
 * Feed it one call per camera frame. Landmarks must already be mirrored for the front camera
 * (so x grows toward the user's right) and be upright relative to the screen.
 */
class GestureEngine(config: Config = Config()) {

    var config: Config = config
        set(value) {
            if (value.mode != field.mode) resetTracking()
            field = value
        }

    var paused = false
        private set

    /** The current stable pose, for showing on screen. */
    var pose = Pose.NONE
        private set

    private class S(val x: Float, val y: Float, val t: Long)

    // swipe tracking
    private val tipHist = ArrayDeque<S>()
    private var lastSwipeT = Long.MIN_VALUE / 2
    private var lastSwipeDir: Dir? = null

    // stillness
    private val wristHist = ArrayDeque<S>()

    // pose hold
    private var poseSince = 0L
    private var candidate = Pose.NONE
    private var candidateSince = 0L
    /** Pose whose action already fired; it must change before firing again. */
    private var latched = Pose.NONE

    // cursor
    private var cx = 0.5f
    private var cy = 0.5f
    private var cursorInit = false
    private val cursorHist = ArrayDeque<S>()
    private var pinched = false
    private var pinchStartT = 0L
    private var ax = 0f
    private var ay = 0f
    private var pinchConsumed = false
    private var cursorShown = false

    companion object {
        const val POSE_DEBOUNCE_MS = 120L
        const val STILL_WINDOW_MS = 300L
        const val STILL_MAX = 0.035f
        const val AFTER_SWIPE_QUIET_MS = 800L
        const val OPPOSITE_BLOCK_MS = 1000L
        const val TAP_MAX_MS = 600L
        const val DRAG_MIN = 0.08f
    }

    fun process(lm: List<P>?, t: Long, aspect: Float = 0.75f): List<Action> {
        val out = mutableListOf<Action>()
        if (lm == null || lm.size < 21) {
            handLost(out)
            return out
        }
        val iso = lm.map { P(it.x * aspect, it.y) }
        updatePose(PoseClassifier.classify(iso), t)
        push(wristHist, S(lm[0].x, lm[0].y, t), STILL_WINDOW_MS)
        val still = isStill(t)

        // Pinch-and-hold toggles pause. In cursor mode (when running) the cursor code handles it,
        // because there a pinch also means tap.
        if (paused || config.mode == Mode.SWIPE) {
            if (config.pinchPause && pose == Pose.PINCH && latched != Pose.PINCH &&
                t - poseSince >= config.pauseHoldMs && still
            ) {
                togglePause(out, t, iso)
                return out
            }
        }
        if (paused) {
            hideCursor(out)
            return out
        }

        when (config.mode) {
            Mode.EYES -> {} // handled by EyeEngine
            Mode.SWIPE -> {
                trackSwipe(lm, t, out)
                if (out.isEmpty()) firePose(out, t, still)
            }
            Mode.CURSOR -> {
                cursor(lm, iso, t, out)
                if (!pinched) firePose(out, t, still)
                out += Action.Cursor(cx, cy, pinched, true)
                cursorShown = true
            }
        }
        return out
    }

    // ---------- swipes ----------

    private fun trackSwipe(lm: List<P>, t: Long, out: MutableList<Action>) {
        if (pose == Pose.PINCH) {
            tipHist.clear()
            return
        }
        // Track the palm centre (wrist + knuckles), not the fingertip: changing hand shape
        // (fist -> point) moves the fingertip fast but leaves the palm where it is.
        val px = (lm[0].x + lm[5].x + lm[9].x + lm[13].x + lm[17].x) / 5f
        val py = (lm[0].y + lm[5].y + lm[9].y + lm[13].y + lm[17].y) / 5f
        push(tipHist, S(px, py, t), config.swipeTimeMs)
        if (t - lastSwipeT < config.cooldownMs || tipHist.size < 3) return
        // Distance travelled to the current point from the farthest point in the window, per direction,
        // so a small wobble or wind-up just before the flick doesn't hide it.
        val b = tipHist.last()
        var minX = b.x; var maxX = b.x; var minY = b.y; var maxY = b.y
        for (s in tipHist) {
            minX = minOf(minX, s.x); maxX = maxOf(maxX, s.x)
            minY = minOf(minY, s.y); maxY = maxOf(maxY, s.y)
        }
        val right = b.x - minX
        val left = maxX - b.x
        val down = b.y - minY
        val up = maxY - b.y
        val spanX = maxX - minX
        val spanY = maxY - minY
        val dist = config.swipeDist
        val h = maxOf(right, left)
        val v = maxOf(down, up)
        val moved = when {
            h > dist && h > 1.6f * spanY -> if (right >= left) Dir.RIGHT else Dir.LEFT
            // the camera frame is taller than wide, so vertical needs a bit less
            v > dist * 0.8f && v > 1.6f * spanX -> if (down >= up) Dir.DOWN else Dir.UP
            else -> return
        }
        tipHist.clear()
        // Bringing the hand back after a swipe looks like a swipe the other way: ignore it.
        if (lastSwipeDir == opposite(moved) && t - lastSwipeT < OPPOSITE_BLOCK_MS) return
        lastSwipeT = t
        lastSwipeDir = moved
        latched = pose // don't fire the pose action of the hand that just swiped
        out += Action.Swipe(if (config.reverse) opposite(moved) else moved)
    }

    private fun opposite(d: Dir) = when (d) {
        Dir.LEFT -> Dir.RIGHT
        Dir.RIGHT -> Dir.LEFT
        Dir.UP -> Dir.DOWN
        Dir.DOWN -> Dir.UP
    }

    // ---------- held poses ----------

    private fun firePose(out: MutableList<Action>, t: Long, still: Boolean) {
        if (pose == latched || !still) return
        if (t - lastSwipeT < AFTER_SWIPE_QUIET_MS) return
        val c = config
        // An open palm is how many people hold their hand anyway, so it needs a longer hold.
        val hold = if (pose == Pose.OPEN_PALM) c.holdMs * 3 / 2 else c.holdMs
        if (t - poseSince < hold) return
        val cursorMode = c.mode == Mode.CURSOR
        val action: Action? = when (pose) {
            Pose.OPEN_PALM -> if (c.palmTap && !cursorMode) Action.Tap(0.5f, 0.5f) else null
            Pose.PEACE -> if (c.peaceDoubleTap) {
                if (cursorMode) Action.DoubleTap(cx, cy) else Action.DoubleTap(0.5f, 0.5f)
            } else null
            Pose.FIST -> if (c.fistBack) Action.Back else null
            Pose.THUMBS_UP -> if (c.thumbHome) Action.Home else null
            else -> null
        }
        if (action != null) {
            out += action
            latched = pose
            tipHist.clear()
        }
    }

    // ---------- air cursor ----------

    private fun cursor(lm: List<P>, iso: List<P>, t: Long, out: MutableList<Action>) {
        // Follow the index knuckle: it stays put when the fingers close into a pinch.
        val mx = lm[5].x
        val my = lm[5].y
        val g = config.cursorGain
        val tx = ((mx - 0.5f) * g + 0.5f).coerceIn(0f, 1f)
        val ty = ((my - 0.5f) * g + 0.5f).coerceIn(0f, 1f)
        if (!cursorInit) {
            cx = tx; cy = ty; cursorInit = true
        } else {
            // smooth more when moving slowly (steady aim), less when moving fast (no lag)
            val alpha = (0.25f + hypot(tx - cx, ty - cy) * 6f).coerceIn(0.25f, 0.9f)
            cx += (tx - cx) * alpha
            cy += (ty - cy) * alpha
        }
        push(cursorHist, S(cx, cy, t), 400)

        val now = PoseClassifier.isPinch(iso, pinched)
        if (!pinched && now) {
            pinched = true
            pinchStartT = t
            pinchConsumed = false
            // aim from just before the fingers closed, since closing them nudges the cursor
            val s = sampleBefore(t - 100)
            ax = s.x; ay = s.y
            return
        }
        if (pinched && now) {
            if (!pinchConsumed && config.pinchPause && t - pinchStartT >= config.pauseHoldMs &&
                hypot(cx - ax, cy - ay) < 0.05f
            ) {
                togglePause(out, t, iso)
            }
            return
        }
        if (pinched && !now) {
            pinched = false
            if (pinchConsumed) return
            val end = sampleBefore(t - 70)
            val moved = hypot(end.x - ax, end.y - ay)
            val held = t - pinchStartT
            out += when {
                moved > DRAG_MIN -> Action.Drag(ax, ay, end.x, end.y)
                held < TAP_MAX_MS -> Action.Tap(ax, ay)
                else -> Action.LongPress(ax, ay)
            }
            latched = pose
        }
    }

    private fun sampleBefore(t: Long): S {
        var best = cursorHist.firstOrNull() ?: return S(cx, cy, t)
        for (s in cursorHist) if (s.t <= t) best = s
        return best
    }

    private fun hideCursor(out: MutableList<Action>) {
        if (cursorShown) {
            out += Action.Cursor(cx, cy, false, false)
            cursorShown = false
        }
    }

    // ---------- shared ----------

    private fun togglePause(out: MutableList<Action>, t: Long, iso: List<P>) {
        paused = !paused
        latched = Pose.PINCH
        tipHist.clear()
        // the fingers are still pinched: make sure letting go doesn't tap
        pinched = config.mode == Mode.CURSOR && PoseClassifier.isPinch(iso, true)
        pinchConsumed = true
        out += Action.Paused(paused)
        if (paused) hideCursor(out)
        lastSwipeT = t
    }

    private fun updatePose(raw: Pose, t: Long) {
        if (raw == pose) {
            candidate = raw
            return
        }
        if (raw != candidate) {
            candidate = raw
            candidateSince = t
        }
        // ignore one-frame flickers; switch once the new pose has lasted a moment
        if (pose == Pose.NONE || t - candidateSince >= POSE_DEBOUNCE_MS) {
            pose = raw
            poseSince = t
            latched = Pose.NONE
        }
    }

    private fun isStill(t: Long): Boolean {
        val first = wristHist.firstOrNull() ?: return false
        if (t - first.t < STILL_WINDOW_MS * 2 / 3) return false
        val last = wristHist.last()
        return wristHist.all { hypot(it.x - last.x, it.y - last.y) < STILL_MAX }
    }

    private fun push(q: ArrayDeque<S>, s: S, windowMs: Long) {
        q.addLast(s)
        while (q.isNotEmpty() && s.t - q.first().t > windowMs) q.removeFirst()
    }

    private fun handLost(out: MutableList<Action>) {
        resetTracking()
        hideCursor(out)
    }

    private fun resetTracking() {
        tipHist.clear()
        wristHist.clear()
        cursorHist.clear()
        pose = Pose.NONE
        candidate = Pose.NONE
        latched = Pose.NONE
        pinched = false
        pinchConsumed = false
        cursorInit = false
    }
}
