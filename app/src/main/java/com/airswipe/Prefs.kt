package com.airswipe

import android.content.SharedPreferences

object Prefs {
    const val FILE = "airswipe"
    fun dist(p: SharedPreferences) = p.getInt("dist", 22) / 100f      // fraction of camera frame
    fun time(p: SharedPreferences) = p.getInt("time", 380).toLong()    // ms
    fun cool(p: SharedPreferences) = p.getInt("cool", 700).toLong()    // ms
    fun reverse(p: SharedPreferences) = p.getBoolean("reverse", false)
}
