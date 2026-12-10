package com.airswipe

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var col: LinearLayout
    private lateinit var status: TextView
    private lateinit var camBtn: Button
    private lateinit var a11yBtn: Button
    private lateinit var runBtn: Button
    private val ui = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1000)
        }
    }
    private var cameraAsked = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(if (bold) 16 else 6), 0, dp(4))
    }.also { col.addView(it) }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        setOnClickListener { onClick() }
    }.also { col.addView(it) }

    private fun toggle(label: String, key: String, def: Boolean = true) {
        @Suppress("UseSwitchCompatOrMaterialCode")
        val sw = Switch(this).apply {
            text = label
            textSize = 15f
            isChecked = prefs.getBoolean(key, def)
            minHeight = dp(48)
            setOnCheckedChangeListener { _: CompoundButton, c: Boolean -> prefs.edit().putBoolean(key, c).apply() }
        }
        col.addView(sw)
    }

    private fun slider(label: String, key: String, min: Int, max: Int, def: Int, show: (Int) -> String) {
        val lbl = text("", 14f)
        val sb = SeekBar(this).apply {
            this.max = max - min
            progress = (prefs.getInt(key, def) - min).coerceIn(0, max - min)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        lbl.text = "$label: ${show(sb.progress + min)}"
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                lbl.text = "$label: ${show(p + min)}"
                if (fromUser) prefs.edit().putInt(key, p + min).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        col.addView(sb)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(48))
        }

        text("Use your phone without touching it", 22f, true)
        status = text("", 15f).apply { setTextColor(Color.parseColor("#FF4A1C")) }

        // ---- setup ----
        text("Step 1", 18f, true)
        camBtn = button("Allow camera") { askCamera() }

        text("Step 2", 18f, true)
        text("Open Accessibility, tap Air Swipe (it may be under \"Downloaded apps\" or \"Installed apps\") and turn it on. " +
            "If it's greyed out: tap \"Open app info\" below, then ⋮ (top right) → Allow restricted settings, and try again.", 14f)
        a11yBtn = button("Open Accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("Open app info") { openAppInfo() }

        text("Step 3", 18f, true)
        runBtn = button("Start Air Swipe") { toggleRun() }

        // ---- mode ----
        text("Mode", 18f, true)
        val group = RadioGroup(this)
        val rSwipe = RadioButton(this).apply {
            id = View.generateViewId(); text = "Swipe mode: flick your hand to swipe"; minHeight = dp(48)
        }
        val rCursor = RadioButton(this).apply {
            id = View.generateViewId(); text = "Air cursor: move a pointer, pinch to tap"; minHeight = dp(48)
        }
        val rEyes = RadioButton(this).apply {
            id = View.generateViewId(); text = "Eye mode: glance to swipe, wink to tap"; minHeight = dp(48)
        }
        group.addView(rSwipe)
        group.addView(rCursor)
        group.addView(rEyes)
        group.check(when (prefs.getString("mode", "swipe")) {
            "cursor" -> rCursor.id
            "eyes" -> rEyes.id
            else -> rSwipe.id
        })
        group.setOnCheckedChangeListener { _, id ->
            val m = when (id) { rCursor.id -> "cursor"; rEyes.id -> "eyes"; else -> "swipe" }
            prefs.edit().putString("mode", m).apply()
        }
        text("You can switch modes while Air Swipe is running.", 13f)
        col.addView(group)

        // ---- gestures ----
        text("Hand gestures", 18f, true)
        text("For swipe and air cursor modes. Hold a pose still for about half a second.", 14f)
        toggle("✊ Fist → Back", "fist")
        toggle("👍 Thumbs up → Home", "thumb")
        toggle("✌️ Peace sign → Double tap (like)", "peace")
        toggle("✋ Open palm, held → Tap middle of screen (pause/play). Swipe mode only", "palm")
        toggle("🤏 Pinch and hold 1.5 s → Pause / resume Air Swipe", "pinch")

        // ---- tuning ----
        text("Swipe settings", 18f, true)
        slider("Distance to move (lower = more sensitive)", "dist", 10, 45, 22) { "$it%" }
        slider("Max time for a flick", "time", 150, 700, 380) { "$it ms" }
        slider("Pause between swipes", "cool", 300, 1500, 700) { "$it ms" }
        toggle("Reverse swipe direction", "reverse", false)

        text("Eye mode", 18f, true)
        slider("Eye sensitivity (higher = smaller glances count)", "eyeSens", 1, 10, 5) { "$it" }
        toggle("😉 Wink (either eye) → Tap middle of screen", "eyeWink")
        toggle("😑 Close both eyes 1 s → Pause / resume", "eyeClose")

        text("Pose & cursor settings", 18f, true)
        slider("Hold time for poses", "hold", 300, 1200, 600) { "$it ms" }
        slider("Cursor speed", "gain", 12, 25, 17) { "%.1fx".format(it / 10f) }

        // ---- help ----
        text("How to use", 18f, true)
        text(
            "Swipe mode\n" +
                "• Flick your hand left, right, up or down: the screen swipes the same way. Up = next video.\n" +
                "• Quick, short flicks work best. Slow movements are ignored.\n\n" +
                "Air cursor mode\n" +
                "• A circle follows your hand. Pinch thumb and index finger to tap where it is.\n" +
                "• Pinch, move, let go = drag or scroll.\n" +
                "• Pinch and hold about 1 s = long press.\n\n" +
                "Eye mode\n" +
                "• Glance quickly up, down, left or right and back: the screen swipes that way. Up = next video.\n" +
                "• Move only your eyes, not your head, and come back to the screen within about a second.\n" +
                "• Long looks and reading are ignored. Normal blinks are ignored.\n" +
                "• Wink to tap. Close both eyes for a second to pause or resume.\n" +
                "• Face the phone at 30–50 cm in good light. Glasses with strong reflections can make it worse.\n\n" +
                "Tips\n" +
                "• Prop the phone up. Keep your hand 30–60 cm away, palm facing the screen, in good light.\n" +
                "• The pill at the top right shows what it sees: grey = no hand, green = hand (and the pose it " +
                "recognises), orange = action done, blue = paused.\n" +
                "• Stop it any time from the notification.",
            14f
        )

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        ui.post(ticker)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun askCamera() {
        // if Android won't show the dialog any more (denied twice), send the user to app settings
        if (cameraAsked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            openAppInfo()
            return
        }
        cameraAsked = true
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(perms.toTypedArray(), 1)
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        refresh()
    }

    private fun toggleRun() {
        val i = Intent(this, CameraService::class.java)
        if (CameraService.running) {
            stopService(i)
            return
        }
        if (!hasCamera()) {
            askCamera()
            return
        }
        CameraService.lastError = null
        try {
            ContextCompat.startForegroundService(this, i)
        } catch (e: Exception) {
            CameraService.lastError = "Couldn't start: ${e.message}"
        }
    }

    private fun refresh() {
        val cam = hasCamera()
        val a11y = SwipeService.instance != null
        camBtn.text = if (cam) "✓ Camera allowed" else "Allow camera"
        camBtn.isEnabled = !cam
        a11yBtn.text = if (a11y) "✓ Accessibility is on" else "Open Accessibility settings"
        runBtn.text = if (CameraService.running) "Stop Air Swipe" else "Start Air Swipe"
        status.text = CameraService.lastError ?: when {
            !cam -> "Do step 1 to continue."
            !a11y -> "Do step 2 so Air Swipe can control the screen."
            CameraService.running -> "Running. Switch to any app and use your hand."
            else -> "Ready. Tap Start Air Swipe."
        }
    }
}
