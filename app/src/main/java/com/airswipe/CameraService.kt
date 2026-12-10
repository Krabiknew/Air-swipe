package com.airswipe

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.airswipe.engine.Action
import com.airswipe.engine.Config
import com.airswipe.engine.Dir
import com.airswipe.engine.EyeEngine
import com.airswipe.engine.EyeFeatures
import com.airswipe.engine.GestureEngine
import com.airswipe.engine.Mode
import com.airswipe.engine.P
import com.airswipe.engine.Pose
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Runs the front camera and hand tracking in the background and turns hand gestures into actions. */
class CameraService : LifecycleService() {

    companion object {
        @Volatile var running = false
        @Volatile var lastError: String? = null
        const val ACTION_STOP = "com.airswipe.STOP"
        private const val CHANNEL = "airswipe"
    }

    @Volatile private var landmarker: HandLandmarker? = null
    @Volatile private var faceLandmarker: FaceLandmarker? = null
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var executor: ExecutorService? = null
    private var started = false
    private var lastTs = 0L

    private val engine = GestureEngine()
    private val eyeEngine = EyeEngine()
    /** Settings changed on the main thread, picked up by the camera thread on its next frame. */
    @Volatile private var pendingConfig: Config? = null
    private lateinit var prefs: SharedPreferences
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ ->
        pendingConfig = Prefs.config(p)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY) updateRotation()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            if (!startInForeground()) {
                stopSelf()
                return START_NOT_STICKY
            }
            prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            engine.config = Prefs.config(prefs)
            eyeEngine.config = engine.config
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            getSystemService(DisplayManager::class.java)
                .registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
            startCamera()
        }
        return START_NOT_STICKY
    }

    private fun startInForeground(): Boolean {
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
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Air Swipe is on")
            .setContentText("Watching for gestures. Tap Stop to turn off.")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
        return try {
            val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
            ServiceCompat.startForeground(this, 1, n, type)
            true
        } catch (e: Exception) {
            lastError = "Couldn't start: ${e.message}. Make sure camera access is allowed."
            false
        }
    }

    private fun startCamera() {
        val ex = Executors.newSingleThreadExecutor()
        executor = ex
        // load the tracker for the current mode now, so a loading error shows up right away
        try {
            if (engine.config.mode == Mode.EYES) faceTracker() else handTracker()
        } catch (e: Exception) {
            lastError = "Tracker failed to load: ${e.message}"
            stopSelf()
            return
        }

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!started) return@addListener
            try {
                val p = future.get()
                provider = p
                val a = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetRotation(currentRotation())
                    .build()
                a.setAnalyzer(ex) { analyze(it) }
                analysis = a
                p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, a)
                running = true
                lastError = null
                SwipeService.instance?.setState(SwipeService.State.NO_HAND, "")
            } catch (e: Exception) {
                lastError = "Camera failed to start: ${e.message}"
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun handTracker(): HandLandmarker = landmarker ?: HandLandmarker.createFromOptions(
        this,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.6f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build()
    ).also { landmarker = it }

    private fun faceTracker(): FaceLandmarker = faceLandmarker ?: FaceLandmarker.createFromOptions(
        this,
        FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumFaces(1)
            .setOutputFaceBlendshapes(true)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build()
    ).also { faceLandmarker = it }

    private fun currentRotation(): Int =
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0

    /** Keep camera images upright for the current screen orientation, so "up" is always screen-up. */
    private fun updateRotation() {
        analysis?.targetRotation = currentRotation()
    }

    private fun analyze(img: ImageProxy) {
        try {
            analyzeFrame(img)
        } catch (e: Throwable) {
            // never let one bad frame crash the app
            try { img.close() } catch (_: Throwable) { }
        }
    }

    private fun analyzeFrame(img: ImageProxy) {
        if (!running && !started) {
            img.close()
            return
        }
        val rot = img.imageInfo.rotationDegrees
        val raw: Bitmap = try { img.toBitmap() } catch (e: Exception) { img.close(); return }
        img.close()
        val upright = if (rot != 0) {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
        } else raw

        var ts = SystemClock.uptimeMillis()
        if (ts <= lastTs) ts = lastTs + 1
        lastTs = ts

        pendingConfig?.let {
            pendingConfig = null
            val wasCursor = engine.config.mode == Mode.CURSOR
            engine.config = it
            eyeEngine.config = it
            if (wasCursor && it.mode != Mode.CURSOR) SwipeService.instance?.hideCursor()
            if (it.mode != Mode.EYES) eyeEngine.reset()
        }

        if (engine.config.mode == Mode.EYES) eyeFrame(upright, ts) else handFrame(upright, ts)
    }

    private fun handFrame(upright: Bitmap, ts: Long) {
        val tracker = try { handTracker() } catch (e: Exception) { lastError = "Hand tracker failed: ${e.message}"; return }
        val result = tracker.detectForVideo(BitmapImageBuilder(upright).build(), ts)
        // Front camera images are not mirrored: flip x so "left" is the user's left.
        val hand = result.landmarks().firstOrNull()?.map { P(1f - it.x(), it.y()) }
        val aspect = upright.width.toFloat() / upright.height.toFloat()
        val actions = engine.process(hand, ts, aspect)

        if (!running) return // stopped while this frame was being processed
        val svc = SwipeService.instance ?: return
        for (a in actions) svc.perform(a)
        when {
            engine.paused -> svc.setState(SwipeService.State.PAUSED, "Paused")
            hand == null -> svc.setState(SwipeService.State.NO_HAND, "")
            else -> svc.setState(SwipeService.State.HAND, poseLabel(engine.pose, engine.config))
        }
    }

    private fun eyeFrame(upright: Bitmap, ts: Long) {
        val tracker = try { faceTracker() } catch (e: Exception) { lastError = "Face tracker failed: ${e.message}"; return }
        val result = tracker.detectForVideo(BitmapImageBuilder(upright).build(), ts)
        val face = result.faceLandmarks().firstOrNull()?.map { P(1f - it.x(), it.y()) }
        val shapes: Map<String, Float> = result.faceBlendshapes().orElse(null)?.firstOrNull()
            ?.associate { it.categoryName() to it.score() } ?: emptyMap()
        val eyes = face?.let { EyeFeatures.from(it, shapes) }
        val actions = eyeEngine.process(eyes, ts)

        if (!running) return
        val svc = SwipeService.instance ?: return
        for (a in actions) svc.perform(a)
        when {
            eyeEngine.paused -> svc.setState(SwipeService.State.PAUSED, "Paused")
            eyes == null -> svc.setState(SwipeService.State.NO_HAND, "No face")
            else -> svc.setState(SwipeService.State.HAND, when (eyeEngine.looking) {
                Dir.LEFT -> "Eyes ←"; Dir.RIGHT -> "Eyes →"; Dir.UP -> "Eyes ↑"; Dir.DOWN -> "Eyes ↓"; null -> "Eyes"
            })
        }
    }

    /** Small hint in the status pill so you can see which pose it recognises. */
    private fun poseLabel(p: Pose, c: Config): String = when (p) {
        Pose.FIST -> if (c.fistBack) "Fist → Back" else ""
        Pose.THUMBS_UP -> if (c.thumbHome) "Thumb → Home" else ""
        Pose.PEACE -> if (c.peaceDoubleTap) "✌ → Double tap" else ""
        Pose.OPEN_PALM -> if (c.palmTap && c.mode == Mode.SWIPE) "Palm → Tap" else ""
        Pose.PINCH -> if (c.mode == Mode.CURSOR) "Pinch" else if (c.pinchPause) "Hold to pause" else ""
        else -> ""
    }

    override fun onDestroy() {
        running = false
        started = false
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        try { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) } catch (_: Exception) { }
        SwipeService.instance?.setState(SwipeService.State.OFF, "")
        SwipeService.instance?.hideCursor()
        try { provider?.unbindAll() } catch (_: Exception) { }
        executor?.let { ex ->
            ex.execute {
                try { landmarker?.close() } catch (_: Throwable) { }
                try { faceLandmarker?.close() } catch (_: Throwable) { }
                landmarker = null
                faceLandmarker = null
                SwipeService.instance?.setState(SwipeService.State.OFF, "")
                SwipeService.instance?.hideCursor()
            }
            ex.shutdown()
        }
        super.onDestroy()
    }
}
