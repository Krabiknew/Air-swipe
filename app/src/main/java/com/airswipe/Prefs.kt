package com.airswipe

import android.content.SharedPreferences
import com.airswipe.engine.Config
import com.airswipe.engine.Mode

object Prefs {
    const val FILE = "airswipe"

    fun config(p: SharedPreferences) = Config(
        mode = if (p.getString("mode", "swipe") == "cursor") Mode.CURSOR else Mode.SWIPE,
        swipeDist = p.getInt("dist", 22) / 100f,
        swipeTimeMs = p.getInt("time", 380).toLong(),
        cooldownMs = p.getInt("cool", 700).toLong(),
        reverse = p.getBoolean("reverse", false),
        palmTap = p.getBoolean("palm", true),
        peaceDoubleTap = p.getBoolean("peace", true),
        fistBack = p.getBoolean("fist", true),
        thumbHome = p.getBoolean("thumb", true),
        pinchPause = p.getBoolean("pinch", true),
        holdMs = p.getInt("hold", 600).toLong(),
        cursorGain = p.getInt("gain", 17) / 10f,
    )
}
