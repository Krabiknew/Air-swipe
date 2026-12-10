package com.airswipe.engine

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EyeEngineTest {
    private val frame = 33L
    private var t = 1_000L
    private val rnd = java.util.Random(7)

    private fun EyeEngine.feed(frames: List<EyeFrame?>) = frames.flatMap { f -> process(f, t).also { t += frame } }

    private fun eyes(x: Float = 0f, y: Float = 0f, bl: Float = 0.05f, br: Float = 0.05f, noise: Float = 0.01f) =
        EyeFrame(x + n(noise), y + n(noise * 3), bl, br)
    private fun n(a: Float) = (rnd.nextFloat() - 0.5f) * 2 * a
    private fun hold(ms: Long, f: () -> EyeFrame?) = List((ms / frame).toInt()) { f() }

    /** look in a direction for ms, then come back to rest */
    private fun glance(x: Float, y: Float, ms: Long) = hold(ms) { eyes(x, y) } + hold(500) { eyes() }

    private fun ready() = EyeEngine().also { it.feed(hold(800) { eyes() }) }

    @Test fun glanceEachWay() {
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), ready().feed(glance(0.15f, 0f, 300)))
        assertEquals(listOf<Action>(Action.Swipe(Dir.LEFT)), ready().feed(glance(-0.15f, 0f, 300)))
        assertEquals(listOf<Action>(Action.Swipe(Dir.UP)), ready().feed(glance(0f, 0.5f, 300)))
        assertEquals(listOf<Action>(Action.Swipe(Dir.DOWN)), ready().feed(glance(0f, -0.5f, 300)))
    }

    @Test fun smallEyeMovementsIgnored() {
        // reading-sized movements, several seconds
        val e = ready()
        val a = e.feed(List(300) { i -> eyes(0.04f * sin(i / 3f), 0.1f * cos(i / 5f)) })
        assertTrue(a.isEmpty(), "$a")
    }

    @Test fun longLookIsNotAGlance() {
        val e = ready()
        assertTrue(e.feed(glance(0.15f, 0f, 2000)).isEmpty())
    }

    @Test fun worksFromAnyRestingPosition() {
        // phone held low: eyes rest looking down
        val e = EyeEngine()
        e.feed(hold(800) { eyes(0.03f, -0.3f) })
        val a = e.feed(hold(300) { eyes(0.03f, 0.25f) } + hold(500) { eyes(0.03f, -0.3f) })
        assertEquals(listOf<Action>(Action.Swipe(Dir.UP)), a)
    }

    @Test fun adaptsToNewRestingPosition() {
        val e = ready()
        // user re-positions and looks a bit to the right for a long time
        e.feed(hold(6000) { eyes(0.15f, 0f) })
        // a glance to the left from there, back to the new rest
        val a = e.feed(hold(300) { eyes(0f, 0f) } + hold(500) { eyes(0.15f, 0f) })
        assertEquals(listOf<Action>(Action.Swipe(Dir.LEFT)), a, "$a")
    }

    @Test fun normalBlinksDoNothing() {
        val e = ready()
        val blink = hold(130) { eyes(bl = 0.9f, br = 0.9f) } + hold(1500) { eyes() }
        assertTrue(e.feed(blink + blink + blink).isEmpty())
    }

    @Test fun blinkDuringGlanceStillWorks() {
        val e = ready()
        val a = e.feed(hold(150) { eyes(0.15f) } + hold(100) { eyes(0.15f, bl = 0.9f, br = 0.9f) } +
            hold(150) { eyes(0.15f) } + hold(500) { eyes() })
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), a)
    }

    @Test fun winkTaps() {
        val e = ready()
        val a = e.feed(hold(400) { eyes(bl = 0.8f, br = 0.1f) } + hold(500) { eyes() })
        assertEquals(listOf<Action>(Action.Tap(0.5f, 0.5f)), a)
        val b = e.feed(hold(400) { eyes(bl = 0.1f, br = 0.8f) } + hold(500) { eyes() })
        assertEquals(listOf<Action>(Action.Tap(0.5f, 0.5f)), b, "either eye")
    }

    @Test fun lopsidedBlinkIsNotAWink() {
        val e = ready()
        // one eye closes a moment before the other
        val a = e.feed(hold(70) { eyes(bl = 0.8f, br = 0.2f) } + hold(130) { eyes(bl = 0.9f, br = 0.9f) } + hold(500) { eyes() })
        assertTrue(a.isEmpty(), "$a")
    }

    @Test fun closeEyesPausesAndResumes() {
        val e = ready()
        val a = e.feed(hold(1300) { eyes(bl = 0.9f, br = 0.9f) } + hold(500) { eyes() })
        assertEquals(listOf<Action>(Action.Paused(true)), a)
        // nothing works while paused
        assertTrue(e.feed(glance(0.15f, 0f, 300) + hold(400) { eyes(bl = 0.8f, br = 0.1f) }).isEmpty())
        val b = e.feed(hold(1300) { eyes(bl = 0.9f, br = 0.9f) } + hold(500) { eyes() })
        assertEquals(listOf<Action>(Action.Paused(false)), b)
        assertEquals(listOf<Action>(Action.Swipe(Dir.RIGHT)), e.feed(glance(0.15f, 0f, 300)))
    }

    @Test fun lookingDownWithHeavyLidsDoesNotPause() {
        val e = ready()
        // looking down makes eyelids droop a bit: blink scores ~0.5
        val a = e.feed(hold(3000) { eyes(0f, -0.5f, bl = 0.5f, br = 0.5f) })
        assertTrue(a.none { it is Action.Paused }, "$a")
    }

    @Test fun cooldownBetweenGlances() {
        val e = ready()
        val a = e.feed(hold(200) { eyes(0.15f) } + hold(150) { eyes() } + hold(200) { eyes(0.15f) } + hold(500) { eyes() })
        assertEquals(1, a.size, "$a")
    }

    @Test fun disabledOptions() {
        val e = EyeEngine(Config(mode = Mode.EYES, eyeWinkTap = false, eyeClosePause = false))
        e.feed(hold(800) { eyes() })
        assertTrue(e.feed(hold(400) { eyes(bl = 0.8f, br = 0.1f) } + hold(1500) { eyes(bl = 0.9f, br = 0.9f) } + hold(500) { eyes() }).isEmpty())
    }

    @Test fun sensitivity() {
        val small = { e: EyeEngine -> e.feed(glance(0.08f, 0f, 300)) }
        assertTrue(small(EyeEngine(Config(mode = Mode.EYES, eyeSensitivity = 1)).also { it.feed(hold(800) { eyes(noise = 0f) }) }).isEmpty())
        assertEquals(1, small(EyeEngine(Config(mode = Mode.EYES, eyeSensitivity = 10)).also { it.feed(hold(800) { eyes(noise = 0f) }) }).size)
    }

    @Test fun reverse() {
        val e = EyeEngine(Config(mode = Mode.EYES, reverse = true))
        e.feed(hold(800) { eyes() })
        assertEquals(listOf<Action>(Action.Swipe(Dir.LEFT)), e.feed(glance(0.15f, 0f, 300)))
    }

    @Test fun faceLostResets() {
        val e = ready()
        val a = e.feed(hold(200) { eyes(0.15f) } + listOf(null, null) + hold(500) { eyes() })
        assertTrue(a.isEmpty(), "$a")
        assertTrue(!e.faceSeen || e.looking == null)
    }

    // ---------- turning face landmarks into eye data ----------

    /** Fake 478-point face: eye corners and irises placed, everything else at the centre. */
    private fun face(irisShift: Float, rollDeg: Float = 0f): List<P> {
        val pts = MutableList(478) { P(0.5f, 0.5f) }
        val r = Math.toRadians(rollDeg.toDouble())
        fun place(i: Int, x: Float, y: Float) {
            val dx = x - 0.5f; val dy = y - 0.45f
            pts[i] = P(0.5f + (dx * cos(r) - dy * sin(r)).toFloat(), 0.45f + (dx * sin(r) + dy * cos(r)).toFloat())
        }
        // screen-left eye: corners 33 / 133; screen-right eye: 362 / 263
        place(33, 0.36f, 0.45f); place(133, 0.46f, 0.45f)
        place(362, 0.54f, 0.45f); place(263, 0.64f, 0.45f)
        // irises (numbered the other way round on purpose: the code must pair them by position)
        place(473, 0.41f + irisShift, 0.45f)
        place(468, 0.59f + irisShift, 0.45f)
        return pts
    }

    @Test fun featuresGazeDirection() {
        val c = assertNotNull(EyeFeatures.from(face(0f), emptyMap()))
        assertTrue(kotlin.math.abs(c.gazeX) < 0.01f, "centre ${c.gazeX}")
        val r = assertNotNull(EyeFeatures.from(face(0.02f), emptyMap()))
        assertTrue(r.gazeX > 0.15f, "right ${r.gazeX}")
        val l = assertNotNull(EyeFeatures.from(face(-0.02f), emptyMap()))
        assertTrue(l.gazeX < -0.15f, "left ${l.gazeX}")
    }

    @Test fun featuresIgnoreHeadTilt() {
        for (roll in listOf(-25f, 0f, 25f)) {
            val f = assertNotNull(EyeFeatures.from(face(0.02f, roll), emptyMap()))
            assertTrue(f.gazeX in 0.15f..0.25f, "roll $roll -> ${f.gazeX}")
        }
    }

    @Test fun featuresUpDownAndBlinks() {
        val f = assertNotNull(EyeFeatures.from(face(0f), mapOf(
            "eyeLookUpLeft" to 0.6f, "eyeLookUpRight" to 0.5f, "eyeLookDownLeft" to 0.1f, "eyeLookDownRight" to 0f,
            "eyeBlinkLeft" to 0.7f, "eyeBlinkRight" to 0.2f)))
        assertTrue(kotlin.math.abs(f.gazeY - 0.5f) < 1e-4f)
        assertEquals(0.7f, f.blinkL); assertEquals(0.2f, f.blinkR)
    }

    @Test fun featuresNeedFullMesh() = assertEquals(null, EyeFeatures.from(List(468) { P(0f, 0f) }, emptyMap()))
}
