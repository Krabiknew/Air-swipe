package com.airswipe.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PoseClassifierTest {
    private fun iso(l: List<P>, aspect: Float = 0.75f) = l.map { P(it.x * aspect, it.y) }
    private fun cls(l: List<P>) = PoseClassifier.classify(iso(l))

    private val angles = listOf(-35f, -15f, 0f, 15f, 35f)
    private val scales = listOf(0.08f, 0.16f, 0.25f)

    @Test fun openPalm() { for (a in angles) for (s in scales) assertEquals(Pose.OPEN_PALM, cls(Hands.open(angle = a, scale = s)), "a=$a s=$s") }
    @Test fun fist() { for (a in angles) for (s in scales) assertEquals(Pose.FIST, cls(Hands.fist(angle = a, scale = s)), "a=$a s=$s") }
    @Test fun point() { for (a in angles) for (s in scales) assertEquals(Pose.POINT, cls(Hands.point(angle = a, scale = s)), "a=$a s=$s") }
    @Test fun peace() { for (a in angles) for (s in scales) assertEquals(Pose.PEACE, cls(Hands.peace(angle = a, scale = s)), "a=$a s=$s") }

    @Test fun thumbsUp() {
        for (a in listOf(-115f, -90f, -65f)) for (s in scales) {
            val right = Hands.thumbsUp(angle = a, scale = s)
            val left = right.map { P(1f - it.x, it.y) } // the other hand is a mirror image
            assertEquals(Pose.THUMBS_UP, cls(right), "right a=$a s=$s")
            assertEquals(Pose.THUMBS_UP, cls(left), "left a=$a s=$s")
        }
    }

    @Test fun pinch() {
        for (s in scales) {
            assertEquals(Pose.PINCH, cls(Hands.pinch(scale = s, othersUp = true)), "ok-sign s=$s")
            assertEquals(Pose.PINCH, cls(Hands.pinch(scale = s, othersUp = false)), "closed s=$s")
        }
    }

    @Test fun pinchOpenIsNotPinch() {
        val l = iso(Hands.pinchOpen())
        assertTrue(PoseClassifier.pinchRatio(l) > PoseClassifier.PINCH_OFF, "ratio ${PoseClassifier.pinchRatio(l)}")
        assertTrue(cls(Hands.pinchOpen()) != Pose.PINCH)
    }

    @Test fun fistIsNeverPinchOrThumbsUp() {
        for (a in angles) {
            val l = iso(Hands.fist(angle = a))
            assertTrue(!PoseClassifier.isPinch(l, true), "fist looked like pinch at $a")
            assertTrue(!PoseClassifier.thumbsUp(l), "fist looked like thumbs up at $a")
        }
    }

    @Test fun otherHandWorksToo() {
        fun m(l: List<P>) = l.map { P(1f - it.x, it.y) }
        assertEquals(Pose.OPEN_PALM, cls(m(Hands.open())))
        assertEquals(Pose.FIST, cls(m(Hands.fist())))
        assertEquals(Pose.POINT, cls(m(Hands.point())))
        assertEquals(Pose.PEACE, cls(m(Hands.peace())))
        assertEquals(Pose.PINCH, cls(m(Hands.pinch())))
    }

    @Test fun tooFewPoints() = assertEquals(Pose.NONE, PoseClassifier.classify(listOf(P(0f, 0f))))
}
