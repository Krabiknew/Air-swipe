package com.airswipe.engine

/** A landmark in camera-image coordinates: x and y from 0 to 1, y pointing down. */
data class P(val x: Float, val y: Float)

enum class Pose { NONE, OPEN_PALM, FIST, THUMBS_UP, PEACE, POINT, PINCH, OTHER }

enum class Mode { SWIPE, CURSOR, EYES }

enum class Dir { LEFT, RIGHT, UP, DOWN }

data class Config(
    val mode: Mode = Mode.SWIPE,
    /** How far the fingertip must travel, as a fraction of the camera frame. */
    val swipeDist: Float = 0.22f,
    /** The travel must happen within this time. */
    val swipeTimeMs: Long = 380,
    /** Minimum time between two swipes. */
    val cooldownMs: Long = 700,
    val reverse: Boolean = false,
    val palmTap: Boolean = true,
    val peaceDoubleTap: Boolean = true,
    val fistBack: Boolean = true,
    val thumbHome: Boolean = true,
    val pinchPause: Boolean = true,
    /** How long a hand pose must be held still before it acts. */
    val holdMs: Long = 600,
    /** How long a pinch must be held still to pause or resume. */
    val pauseHoldMs: Long = 1500,
    /** Cursor speed: the middle 1/gain of the camera frame covers the whole screen. */
    val cursorGain: Float = 1.7f,
    /** Eye mode: 1 (needs a big glance) to 10 (reacts to small glances). */
    val eyeSensitivity: Int = 5,
    val eyeWinkTap: Boolean = true,
    val eyeClosePause: Boolean = true,
)

/** What the engine wants the phone to do. Screen positions are fractions 0..1 of the screen. */
sealed class Action {
    data class Swipe(val dir: Dir) : Action()
    data class Tap(val x: Float, val y: Float) : Action()
    data class DoubleTap(val x: Float, val y: Float) : Action()
    data class LongPress(val x: Float, val y: Float) : Action()
    data class Drag(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : Action()
    object Back : Action() { override fun toString() = "Back" }
    object Home : Action() { override fun toString() = "Home" }
    data class Paused(val paused: Boolean) : Action()
    data class Cursor(val x: Float, val y: Float, val pressed: Boolean, val visible: Boolean) : Action()
}
