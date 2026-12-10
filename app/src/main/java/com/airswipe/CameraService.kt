package com.airswipe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/** Runs the front camera + hand tracking in the background and turns finger flicks into swipes. */
class CameraService : LifecycleService() {

    companion object {
        @Volatile var running = false
        @Volatile var lastError: String? = null
        const val ACTION_STOP = "com.airswipe.STOP"
        private const val CHANNEL = "airswipe"
    }

    private data class Pt(val x: Float, val y: Float, val t: Long)

    private var landmarker: HandLandmarker? = null
    private var provider: ProcessCameraProvider? = null
    private lateinit var executor: ExecutorService
    private val hist = ArrayDeque<Pt>()
    private var lastSwipe = 0L
    private var lastTs = 0L
    private var started = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            startInForeground()
            startCamera()
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Air Swipe running", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CameraService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Air Swipe is watching for hand swipes")
            .setContentText("Flick your index finger to swipe. Tap Stop to turn off.")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
        ServiceCompat.startForeground(this, 1, n, type)
    }

    private fun startCamera() {
        executor = Executors.newSingleThreadExecutor()
        try {
            val opts = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder()
                        .setModelAssetPath("hand_landmarker.task")
                        .setDelegate(Delegate.CPU)
                        .build()
                )
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.6f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .build()
            landmarker = HandLandmarker.createFromOptions(this, opts)
        } catch (e: Exception) {
            lastError = "Hand tracker failed to load: ${e.message}"
            stopSelf()
            return
        }

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(executor) { analyze(it) }
                p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                running = true
                lastError = null
                SwipeService.instance?.setState(SwipeService.NO_HAND)
            } catch (e: Exception) {
                lastError = "Camera failed to start: ${e.message}"
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(img: ImageProxy) {
        val lm = landmarker
        if (lm == null) { img.close(); return }
        val rot = img.imageInfo.rotationDegrees
        val raw: Bitmap = try { img.toBitmap() } finally { img.close() }
        val upright = if (rot != 0) {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
        } else raw

        var ts = SystemClock.uptimeMillis()
        if (ts <= lastTs) ts = lastTs + 1
        lastTs = ts

        val result = try {
            lm.detectForVideo(BitmapImageBuilder(upright).build(), ts)
        } catch (e: Exception) { return }

        val hand = result.landmarks().firstOrNull()
        val svc = SwipeService.instance
        if (hand == null) {
            hist.clear()
            svc?.setState(SwipeService.NO_HAND)
            return
        }
        svc?.setState(SwipeService.HAND)
        val tip = hand[8] // index fingertip
        // Front camera image is un-mirrored: flip x so "left" means the user's left.
        track(1f - tip.x(), tip.y(), ts)
    }

    private fun track(x: Float, y: Float, t: Long) {
        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val dist = Prefs.dist(prefs)
        val window = Prefs.time(prefs)
        val cool = Prefs.cool(prefs)

        hist.addLast(Pt(x, y, t))
        while (hist.isNotEmpty() && t - hist.first().t > window) hist.removeFirst()
        if (t - lastSwipe < cool || hist.size < 3) return

        val a = hist.first()
        val b = hist.last()
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dir = when {
            abs(dx) > dist && abs(dx) > 1.6f * abs(dy) -> if (dx > 0) "right" else "left"
            abs(dy) > dist * 0.8f && abs(dy) > 1.6f * abs(dx) -> if (dy > 0) "down" else "up"
            else -> return
        }
        lastSwipe = t
        hist.clear()
        val out = if (Prefs.reverse(prefs)) when (dir) {
            "left" -> "right"; "right" -> "left"; "up" -> "down"; else -> "up"
        } else dir
        SwipeService.instance?.swipe(out)
    }

    override fun onDestroy() {
        running = false
        SwipeService.instance?.setState(SwipeService.OFF)
        try { provider?.unbindAll() } catch (_: Exception) { }
        if (::executor.isInitialized) {
            executor.execute { landmarker?.close(); landmarker = null }
            executor.shutdown()
        }
        super.onDestroy()
    }
}
