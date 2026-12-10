package com.airswipe

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var camBtn: Button
    private lateinit var a11yBtn: Button
    private lateinit var runBtn: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(40))
        }
        fun text(s: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(4))
        }.also { col.addView(it) }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { onClick() }
        }.also { col.addView(it) }

        text("Swipe your phone without touching it", 22f, true)
        text("Flick your index finger left, right, up or down in front of the front camera. Works in any app: TikTok, YouTube Shorts, photos, the home screen.")

        status = text("", 15f).apply { setTextColor(Color.parseColor("#FF4A1C")) }

        text("Step 1", 18f, true)
        camBtn = button("Allow camera") { askCamera() }

        text("Step 2", 18f, true)
        text("Open Accessibility, tap Air Swipe (it may be under \"Downloaded apps\" or \"Installed apps\") and turn it on. If it's greyed out, use the button below, then tap ⋮ (top right) → Allow restricted settings, and try again.", 14f)
        a11yBtn = button("Open Accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("Open app info (for restricted settings)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        text("Step 3", 18f, true)
        runBtn = button("Start Air Swipe") { toggleRun() }

        text("Settings", 18f, true)
        fun slider(label: String, key: String, min: Int, max: Int, def: Int, unit: String) {
            val lbl = text("", 14f)
            val sb = SeekBar(this).apply {
                this.max = max - min
                progress = prefs.getInt(key, def) - min
            }
            val upd = { lbl.text = "$label: ${sb.progress + min}$unit" }
            upd()
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    upd(); prefs.edit().putInt(key, p + min).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            col.addView(sb)
        }
        slider("How far to move your finger (lower = more sensitive)", "dist", 10, 45, 22, "%")
        slider("Max time for a flick", "time", 150, 700, 380, " ms")
        slider("Pause between swipes", "cool", 200, 1500, 700, " ms")
        CheckBox(this).apply {
            text = "Reverse direction"
            isChecked = Prefs.reverse(prefs)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("reverse", c).apply() }
        }.also { col.addView(it) }

        text("Tips", 18f, true)
        text("• Prop the phone up, hand 30–60 cm from the screen, good light.\n" +
            "• Quick short flicks work best; slow movements are ignored.\n" +
            "• A small dot at the top right shows status: grey = no hand, green = hand seen, orange = swiped.\n" +
            "• Stop it any time from the notification.", 14f)

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun askCamera() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(perms.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        refresh()
    }

    private fun toggleRun() {
        val i = Intent(this, CameraService::class.java)
        if (CameraService.running) {
            stopService(i)
            runBtn.postDelayed({ refresh() }, 300)
            return
        }
        if (!hasCamera()) { askCamera(); return }
        ContextCompat.startForegroundService(this, i)
        runBtn.postDelayed({ refresh() }, 1500)
    }

    private fun refresh() {
        val cam = hasCamera()
        val a11y = SwipeService.instance != null
        camBtn.text = if (cam) "✓ Camera allowed" else "Allow camera"
        camBtn.isEnabled = !cam
        a11yBtn.text = if (a11y) "✓ Accessibility on" else "Open Accessibility settings"
        runBtn.text = if (CameraService.running) "Stop Air Swipe" else "Start Air Swipe"
        status.text = CameraService.lastError
            ?: when {
                !cam -> "Do step 1 to continue."
                !a11y -> "Do step 2 so Air Swipe can swipe for you."
                CameraService.running -> "Running. Switch to any app and flick your finger."
                else -> "Ready. Tap Start Air Swipe."
            }
        status.visibility = View.VISIBLE
    }
}
