package com.airswipe.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GestureEngineTest {
    private val frame = 33L // ~30 fps
    private var t = 1_000L

    /** Feed frames; returns every action produced. */
    private fun GestureEngine.feed(frames: List<List<P>?>): List<Action> =
        frames.flatMap { f -> process(f, t, 0.75f).also { t += frame } }

    private fun hold(hand: List<P>, ms: Long) = List((ms / frame).toInt()) { hand }

    /** Hand moving in a straight line from (x1,y1) to (x2,y2) over ms. */
    private fun move(make: (Float, Float) -> List<P>, x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): List<List<P>> {
        val n = (ms / frame).toInt().coerceAtLeast(2)
        return List(n + 1) { i -> val k = i / n.toFloat(); make(x1 + (x2 - x1) * k, y1 + (y2 - y1) * k) }
    }

    private val pointAt = { x: Float, y: Float -> Hands.point(x, y) }
    private val openAt = { x: Float, y: Float -> Hands.open(x, y) }

    private fun List<Action>.noCursor() = filter { it !is Action.Cursor }

    // ---------------- swipes ----------------

    @Test fun quickFlickRightSwipesRight() {
        val e = GestureEngine()
        val a = e.feed(hold(Hands.point(0.3f), 200) + move(pointAt, 0.3f, 0.62f, 0.65f, 0.62f, 200))
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), a)
    }

    @Test fun allFourDirections() {
        fun one(x1: Float, y1: Float, x2: Float, y2: Float): List<Action> {
            val e = GestureEngine()
            return e.feed(hold(Hands.point(x1, y1), 200) + move(pointAt, x1, y1, x2, y2, 200))
        }
        assertEquals(listOf<Action>(Action.Swipe(Dir.LEFT)), one(0.7f, 0.6f, 0.35f, 0.6f))
        assertEquals(listOf<Action>(Action.Swipe(Dir.UP)), one(0.5f, 0.75f, 0.5f, 0.45f))
        assertEquals(listOf<Action>(Action.Swipe(Dir.DOWN)), one(0.5f, 0.45f, 0.5f, 0.75f))
    }

    @Test fun swipeWorksWithOpenHandToo() {
        val e = GestureEngine()
        val a = e.feed(move(openAt, 0.3f, 0.62f, 0.7f, 0.62f, 200))
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), a)
    }

    @Test fun slowMovementIsIgnored() {
        val e = GestureEngine()
        assertTrue(e.feed(move(pointAt, 0.25f, 0.62f, 0.75f, 0.62f, 2000)).isEmpty())
    }

    @Test fun shortMovementIsIgnored() {
        val e = GestureEngine()
        assertTrue(e.feed(move(pointAt, 0.4f, 0.62f, 0.5f, 0.62f, 150)).isEmpty())
    }

    @Test fun diagonalIsIgnored() {
        val e = GestureEngine()
        assertTrue(e.feed(move(pointAt, 0.3f, 0.4f, 0.6f, 0.7f, 200)).isEmpty())
    }

    @Test fun reverseSetting() {
        val e = GestureEngine(Config(reverse = true))
        assertEquals(listOf<Action>(Action.Swipe(Dir.LEFT)), e.feed(move(pointAt, 0.3f, 0.62f, 0.7f, 0.62f, 200)))
    }

    @Test fun returnStrokeDoesNotSwipeBack() {
        val e = GestureEngine()
        val a = e.feed(move(pointAt, 0.3f, 0.62f, 0.7f, 0.62f, 200) + move(pointAt, 0.7f, 0.62f, 0.3f, 0.62f, 300))
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), a)
    }

    @Test fun twoSwipesSameWaySeparatedByCooldown() {
        val e = GestureEngine()
        val a = e.feed(
            move(pointAt, 0.7f, 0.62f, 0.3f, 0.62f, 200) +          // swipe left
                move(pointAt, 0.3f, 0.62f, 0.7f, 0.62f, 1200) +     // slow return (ignored)
                move(pointAt, 0.7f, 0.62f, 0.3f, 0.62f, 200)        // swipe left again
        )
        assertEquals(listOf<Action>(Action.Swipe(Dir.LEFT), Action.Swipe(Dir.LEFT)), a)
    }

    @Test fun oneFlickGivesOneSwipe() {
        val e = GestureEngine()
        val a = e.feed(move(pointAt, 0.1f, 0.62f, 0.9f, 0.62f, 350))
        assertEquals(1, a.size)
    }

    @Test fun pinchMovementDoesNotSwipe() {
        val e = GestureEngine()
        val a = e.feed(move({ x, y -> Hands.pinch(x, y) }, 0.3f, 0.62f, 0.7f, 0.62f, 200))
        assertTrue(a.isEmpty(), "$a")
    }

    // ---------------- held poses ----------------

    @Test fun fistHeldGoesBackOnce() {
        val e = GestureEngine()
        val a = e.feed(hold(Hands.fist(), 3000))
        assertEquals(listOf<Action>(Action.Back), a)
    }

    @Test fun fistBriefIsIgnored() {
        val e = GestureEngine()
        assertTrue(e.feed(hold(Hands.fist(), 400)).isEmpty())
    }

    @Test fun thumbsUpGoesHome() {
        val e = GestureEngine()
        assertEquals(listOf<Action>(Action.Home), e.feed(hold(Hands.thumbsUp(), 1500)))
    }

    @Test fun peaceDoubleTapsCenter() {
        val e = GestureEngine()
        assertEquals(listOf<Action>(Action.DoubleTap(0.5f, 0.5f)), e.feed(hold(Hands.peace(), 1500)))
    }

    @Test fun palmTapsCenterAfterLongerHold() {
        val e = GestureEngine()
        assertTrue(e.feed(hold(Hands.open(), 700)).isEmpty(), "palm should need a longer hold")
        assertEquals(listOf<Action>(Action.Tap(0.5f, 0.5f)), e.feed(hold(Hands.open(), 1500)))
    }

    @Test fun pointingDoesNothing() {
        val e = GestureEngine()
        assertTrue(e.feed(hold(Hands.point(), 3000)).isEmpty())
    }

    @Test fun movingPoseDoesNotFire() {
        val e = GestureEngine()
        // fist drifting slowly around: not still, so no Back
        val a = e.feed(move({ x, y -> Hands.fist(x, y) }, 0.3f, 0.5f, 0.7f, 0.7f, 3000))
        assertTrue(a.isEmpty(), "$a")
    }

    @Test fun poseCanRepeatAfterChanging() {
        val e = GestureEngine()
        val a = e.feed(hold(Hands.fist(), 1000) + hold(Hands.point(), 500) + hold(Hands.fist(), 1000))
        assertEquals(listOf<Action>(Action.Back, Action.Back), a)
    }

    @Test fun oneFrameFlickerDoesNotResetHold() {
        val e = GestureEngine()
        val frames = hold(Hands.fist(), 400) + listOf(Hands.point()) + hold(Hands.fist(), 300)
        assertEquals(listOf<Action>(Action.Back), e.feed(frames))
    }

    @Test fun noPalmTapRightAfterSwiping() {
        val e = GestureEngine()
        val a = e.feed(move(openAt, 0.3f, 0.62f, 0.7f, 0.62f, 200) + hold(Hands.open(0.7f), 3000))
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), a)
    }

    @Test fun disabledGesturesDoNothing() {
        val e = GestureEngine(Config(fistBack = false, thumbHome = false, peaceDoubleTap = false, palmTap = false, pinchPause = false))
        val a = e.feed(hold(Hands.fist(), 1500) + hold(Hands.thumbsUp(), 1500) + hold(Hands.peace(), 1500) +
            hold(Hands.open(), 2000) + hold(Hands.pinch(), 2500))
        assertTrue(a.isEmpty(), "$a")
    }

    @Test fun handLeavingResetsHold() {
        val e = GestureEngine()
        val a = e.feed(hold(Hands.fist(), 400) + listOf(null, null) + hold(Hands.fist(), 400))
        assertTrue(a.isEmpty(), "$a")
    }

    // ---------------- pause ----------------

    @Test fun pinchHoldPausesAndResumes() {
        val e = GestureEngine()
        val a = e.feed(hold(Hands.pinch(), 2000))
        assertEquals(listOf<Action>(Action.Paused(true)), a)
        assertTrue(e.paused)
        // while paused nothing happens
        val b = e.feed(hold(Hands.open(), 300) + move(pointAt, 0.3f, 0.62f, 0.7f, 0.62f, 200) + hold(Hands.fist(), 1500))
        assertTrue(b.isEmpty(), "$b")
        // pinch again to resume
        val c = e.feed(hold(Hands.pinch(), 2000))
        assertEquals(listOf<Action>(Action.Paused(false)), c)
        assertTrue(!e.paused)
        // and it works again
        val d = e.feed(hold(Hands.fist(), 1500))
        assertEquals(listOf<Action>(Action.Back), d)
    }

    @Test fun shortPinchDoesNotPause() {
        val e = GestureEngine()
        assertTrue(e.feed(hold(Hands.pinch(), 1000)).isEmpty())
        assertTrue(!e.paused)
    }

    @Test fun pauseSurvivesHandLeaving() {
        val e = GestureEngine()
        e.feed(hold(Hands.pinch(), 2000) + listOf(null, null, null))
        assertTrue(e.paused)
        assertTrue(e.feed(hold(Hands.fist(), 1500)).isEmpty())
    }

    // ---------------- cursor ----------------

    private fun cursorEngine() = GestureEngine(Config(mode = Mode.CURSOR))

    @Test fun cursorFollowsHand() {
        val e = cursorEngine()
        e.feed(hold(Hands.pinchOpen(0.3f, 0.4f), 500))
        val left = e.feed(hold(Hands.pinchOpen(0.3f, 0.4f), 100)).filterIsInstance<Action.Cursor>().last()
        e.feed(move({ x, y -> Hands.pinchOpen(x, y) }, 0.3f, 0.4f, 0.7f, 0.7f, 600))
        val right = e.feed(hold(Hands.pinchOpen(0.7f, 0.7f), 500)).filterIsInstance<Action.Cursor>().last()
        assertTrue(right.x > left.x + 0.3f && right.y > left.y + 0.2f, "$left -> $right")
        assertTrue(right.visible && !right.pressed)
    }

    @Test fun cursorStaysOnScreen() {
        val e = cursorEngine()
        val c = e.feed(hold(Hands.pinchOpen(0.02f, 0.02f), 300)).filterIsInstance<Action.Cursor>().last()
        assertTrue(c.x in 0f..1f && c.y in 0f..1f)
    }

    @Test fun quickPinchTapsWhereCursorWas() {
        val e = cursorEngine()
        val before = e.feed(hold(Hands.pinchOpen(0.4f, 0.5f), 600)).filterIsInstance<Action.Cursor>().last()
        val a = e.feed(hold(Hands.pinch(0.4f, 0.5f), 200) + hold(Hands.pinchOpen(0.4f, 0.5f), 200)).noCursor()
        assertEquals(1, a.size, "$a")
        val tap = a[0] as Action.Tap
        assertTrue(kotlin.math.abs(tap.x - before.x) < 0.03f && kotlin.math.abs(tap.y - before.y) < 0.03f, "$tap vs $before")
    }

    @Test fun pinchDragMakesDrag() {
        val e = cursorEngine()
        e.feed(hold(Hands.pinchOpen(0.5f, 0.7f), 600))
        val a = e.feed(hold(Hands.pinch(0.5f, 0.7f), 150) + move({ x, y -> Hands.pinch(x, y) }, 0.5f, 0.7f, 0.5f, 0.35f, 400) +
            hold(Hands.pinch(0.5f, 0.35f), 100) + hold(Hands.pinchOpen(0.5f, 0.35f), 200)).noCursor()
        assertEquals(1, a.size, "$a")
        val d = a[0] as Action.Drag
        assertTrue(d.y2 < d.y1 - 0.2f, "$d")
    }

    @Test fun mediumPinchLongPresses() {
        val e = cursorEngine()
        e.feed(hold(Hands.pinchOpen(), 600))
        val a = e.feed(hold(Hands.pinch(), 1000) + hold(Hands.pinchOpen(), 200)).noCursor()
        assertEquals(1, a.size, "$a")
        assertTrue(a[0] is Action.LongPress)
    }

    @Test fun cursorPinchHoldPausesWithoutTapping() {
        val e = cursorEngine()
        e.feed(hold(Hands.pinchOpen(), 600))
        val a = e.feed(hold(Hands.pinch(), 2000) + hold(Hands.pinchOpen(), 300)).noCursor()
        assertEquals(listOf<Action>(Action.Paused(true)), a)
        // resume, then letting go must not tap
        val b = e.feed(hold(Hands.pinch(), 2000) + hold(Hands.pinchOpen(), 300)).noCursor()
        assertEquals(listOf<Action>(Action.Paused(false)), b)
        // normal taps work again
        val c = e.feed(hold(Hands.pinch(), 200) + hold(Hands.pinchOpen(), 200)).noCursor()
        assertEquals(1, c.size); assertTrue(c[0] is Action.Tap)
    }

    @Test fun cursorHidesWhenPausedAndWhenHandLeaves() {
        val e = cursorEngine()
        e.feed(hold(Hands.pinchOpen(), 300))
        val gone = e.feed(listOf(null)).filterIsInstance<Action.Cursor>()
        assertEquals(1, gone.size); assertTrue(!gone[0].visible)
        assertTrue(e.feed(listOf(null)).isEmpty(), "hide should be sent once")
    }

    @Test fun cursorModeNoFlickSwipesAndNoPalmTap() {
        val e = cursorEngine()
        val a = e.feed(move(pointAt, 0.3f, 0.62f, 0.7f, 0.62f, 200) + hold(Hands.open(), 2500)).noCursor()
        assertTrue(a.isEmpty(), "$a")
    }

    @Test fun cursorModePeaceDoubleTapsAtCursorAndFistGoesBack() {
        val e = cursorEngine()
        val a = e.feed(hold(Hands.peace(0.3f, 0.5f), 1500) + hold(Hands.fist(), 1500)).noCursor()
        assertEquals(2, a.size, "$a")
        assertTrue(a[0] is Action.DoubleTap && (a[0] as Action.DoubleTap).x < 0.45f, "$a")
        assertEquals(Action.Back, a[1])
    }

    @Test fun switchingModeResets() {
        val e = cursorEngine()
        e.feed(hold(Hands.pinch(), 300))
        e.config = Config(mode = Mode.SWIPE)
        val a = e.feed(hold(Hands.pinchOpen(), 300))
        assertTrue(a.isEmpty(), "$a")
    }

    // ---------------- noise ----------------

    private val rnd = java.util.Random(42)
    private fun jitter(l: List<P>, amt: Float = 0.006f) =
        l.map { P(it.x + (rnd.nextFloat() - 0.5f) * 2 * amt, it.y + (rnd.nextFloat() - 0.5f) * 2 * amt) }

    @Test fun jitteryHandsStillWork() {
        val e = GestureEngine()
        val a = e.feed(
            List(60) { jitter(Hands.point()) } +                  // 2 s of shaky pointing: nothing
                List(45) { jitter(Hands.fist()) } +               // shaky fist: Back
                List(30) { jitter(Hands.point()) } +
                move({ x, y -> jitter(Hands.point(x, y)) }, 0.3f, 0.62f, 0.7f, 0.62f, 200) // swipe
        )
        assertEquals(listOf<Action>(Action.Back, Action.Swipe(Dir.RIGHT)), a)
    }

    @Test fun jitteryCursorTap() {
        val e = cursorEngine()
        e.feed(List(20) { jitter(Hands.pinchOpen(), 0.004f) })
        val a = e.feed(List(6) { jitter(Hands.pinch(), 0.004f) } + List(6) { jitter(Hands.pinchOpen(), 0.004f) }).noCursor()
        assertEquals(1, a.size, "$a"); assertTrue(a[0] is Action.Tap, "$a")
    }

    @Test fun noRandomActionsFromLongShakyIdle() {
        val e = GestureEngine()
        // 20 s of a relaxed, slightly moving hand in no particular pose
        val a = e.feed(List(600) { i ->
            val x = 0.5f + 0.05f * kotlin.math.sin(i / 20f)
            jitter(Hands.make(listOf(Hands.F.HALF, Hands.F.HALF, Hands.F.STRAIGHT, Hands.F.HALF), Hands.T.OUT, cx = x))
        })
        assertTrue(a.isEmpty(), "$a")
    }
}
