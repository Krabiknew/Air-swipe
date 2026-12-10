package com.airswipe.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * One camera frame of eye data.
 * @param gazeX where the irises sit between the eye corners, minus 0.5: positive = looking to the user's right
 * @param gazeY eyes looking up (positive) or down (negative), from the face tracker's eye scores
 * @param blinkL / blinkR how closed each eye is, 0 open to 1 closed
 */
data class EyeFrame(val gazeX: Float, val gazeY: Float, val blinkL: Float, val blinkR: Float)

object EyeFeatures {
    // MediaPipe face mesh: eye corners and iris centres
    private val EYES = listOf(33 to 133, 362 to 263)
    private const val IRIS_A = 468
    private const val IRIS_B = 473

    /**
     * @param lm the 478 face landmarks, already mirrored (x grows toward the user's right)
     * @param shapes the face blendshape scores by name
     */
    fun from(lm: List<P>, shapes: Map<String, Float>): EyeFrame? {
        if (lm.size < 478) return null
        var sum = 0f
        var n = 0
        for (iris in listOf(lm[IRIS_A], lm[IRIS_B])) {
            // pair each iris with the nearest eye, so landmark numbering can't mix them up
            val (i, j) = EYES.minByOrNull { (a, b) ->
                hypot(iris.x - (lm[a].x + lm[b].x) / 2, iris.y - (lm[a].y + lm[b].y) / 2)
            } ?: continue
            // left corner -> right corner on screen
            val a = if (lm[i].x <= lm[j].x) lm[i] else lm[j]
            val b = if (lm[i].x <= lm[j].x) lm[j] else lm[i]
            val ex = b.x - a.x
            val ey = b.y - a.y
            val len2 = ex * ex + ey * ey
            if (len2 < 1e-8f) continue
            // position of the iris along the eye's own axis: works when the head is tilted
            sum += ((iris.x - a.x) * ex + (iris.y - a.y) * ey) / len2
            n++
        }
        if (n == 0) return null
        fun s(k: String) = shapes[k] ?: 0f
        val up = (s("eyeLookUpLeft") + s("eyeLookUpRight")) / 2
        val down = (s("eyeLookDownLeft") + s("eyeLookDownRight")) / 2
        return EyeFrame(sum / n - 0.5f, up - down, s("eyeBlinkLeft"), s("eyeBlinkRight"))
    }
}

/**
 * Eye gestures:
 *  - quick glance left / right / up / down and back -> swipe that way
 *  - wink (one eye closed ~0.3 s) -> tap the middle of the screen
 *  - both eyes closed ~1 s -> pause / resume
 * Gaze is measured against a slowly adapting "resting" position, so it doesn't matter how
 * you hold the phone. Long looks (reading, staring) are ignored: only out-and-back glances count.
 */
class EyeEngine(config: Config = Config(mode = Mode.EYES)) {

    var config: Config = config

    var paused = false
        private set

    /** Direction you're currently glancing, for the status pill. */
    var looking: Dir? = null
        private set

    var faceSeen = false
        private set

    private enum class St { IDLE, OUT, HOLD }

    private var init = false
    private var firstT = 0L
    private var baseX = 0f
    private var baseY = 0f
    private var st = St.IDLE
    private var outDir = Dir.UP
    private var outStart = 0L
    private var lastSwipeT = Long.MIN_VALUE / 2
    private var lastClosedT = Long.MIN_VALUE / 2
    private var closedSince = -1L
    private var closeDone = false
    private var winkSince = -1L
    private var winkDone = false

    companion object {
        const val BASE_X = 0.10f
        const val BASE_Y = 0.35f
        const val WARMUP_MS = 500L
        const val MIN_GLANCE_MS = 60L
        const val MAX_GLANCE_MS = 1200L
        const val AFTER_BLINK_MS = 150L
        const val WINK_MS = 250L
        const val CLOSE_MS = 1000L
        const val CLOSED = 0.65f
        const val WINK_CLOSED = 0.55f
        const val WINK_OPEN = 0.30f
        const val ANY_CLOSED = 0.45f
    }

    private fun scale() = 1.4f - 0.08f * config.eyeSensitivity.coerceIn(1, 10)

    fun process(f: EyeFrame?, t: Long): List<Action> {
        val out = mutableListOf<Action>()
        if (f == null) {
            reset()
            return out
        }
        faceSeen = true
        if (!init) {
            init = true
            firstT = t
            baseX = f.gazeX
            baseY = f.gazeY
        }
        val bl = f.blinkL
        val br = f.blinkR

        // ---- both eyes closed for a second: pause / resume ----
        if (bl > CLOSED && br > CLOSED) {
            if (closedSince < 0) { closedSince = t; closeDone = false }
            if (!closeDone && config.eyeClosePause && t - closedSince >= CLOSE_MS) {
                paused = !paused
                closeDone = true
                st = St.IDLE
                looking = null
                out += Action.Paused(paused)
            }
        } else closedSince = -1
        if (bl > ANY_CLOSED || br > ANY_CLOSED) lastClosedT = t
        if (paused) return out

        // ---- wink: one eye closed, the other open ----
        val wink = (bl > WINK_CLOSED && br < WINK_OPEN) || (br > WINK_CLOSED && bl < WINK_OPEN)
        if (wink) {
            if (winkSince < 0) { winkSince = t; winkDone = false }
            if (!winkDone && config.eyeWinkTap && t - winkSince >= WINK_MS) {
                winkDone = true
                st = St.IDLE
                looking = null
                out += Action.Tap(0.5f, 0.5f)
            }
        } else winkSince = -1

        // ---- glances ----
        // eye-direction readings are unreliable while blinking and just after
        if (t - lastClosedT < AFTER_BLINK_MS || t - firstT < WARMUP_MS) return out
        val thX = BASE_X * scale()
        val thY = BASE_Y * scale()
        val dx = f.gazeX - baseX
        val dy = f.gazeY - baseY
        val nx = abs(dx) / thX
        val ny = abs(dy) / thY
        val back = nx < 0.4f && ny < 0.4f
        when (st) {
            St.IDLE -> {
                if (max(nx, ny) >= 1f) {
                    st = St.OUT
                    outStart = t
                    outDir = if (nx >= ny) (if (dx > 0) Dir.RIGHT else Dir.LEFT) else (if (dy > 0) Dir.UP else Dir.DOWN)
                    looking = outDir
                } else if (nx < 0.5f && ny < 0.5f) {
                    // follow slow changes in how you hold the phone
                    baseX += (f.gazeX - baseX) * 0.03f
                    baseY += (f.gazeY - baseY) * 0.03f
                }
            }
            St.OUT -> {
                if (back) {
                    st = St.IDLE
                    looking = null
                    val dur = t - outStart
                    if (dur in MIN_GLANCE_MS..MAX_GLANCE_MS && t - lastSwipeT >= config.cooldownMs) {
                        lastSwipeT = t
                        out += Action.Swipe(if (config.reverse) opposite(outDir) else outDir)
                    }
                } else if (t - outStart > MAX_GLANCE_MS) {
                    st = St.HOLD // a long look, not a glance
                    looking = null
                }
            }
            St.HOLD -> {
                if (back) st = St.IDLE
                else if (t - outStart > 3000) {
                    // still looking elsewhere after 3 s: that's the new resting position
                    baseX += (f.gazeX - baseX) * 0.05f
                    baseY += (f.gazeY - baseY) * 0.05f
                }
            }
        }
        return out
    }

    private fun opposite(d: Dir) = when (d) {
        Dir.LEFT -> Dir.RIGHT
        Dir.RIGHT -> Dir.LEFT
        Dir.UP -> Dir.DOWN
        Dir.DOWN -> Dir.UP
    }

    fun reset() {
        init = false
        faceSeen = false
        st = St.IDLE
        looking = null
        closedSince = -1
        winkSince = -1
    }
}
