// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.hardware.camera2.CaptureRequest
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.widget.FrameLayout

/**
 * Camera2 preview on a TextureView, built for an HDMI-in "camera".
 *  - picks the camera you chose (or an external one, or the first one);
 *  - keeps retrying when the camera disappears (cable pulled, VRX off);
 *  - [lastFrameMs] is refreshed for every frame, so the app can tell "no video";
 *  - the picture can be rotated in 90-degree steps and the choice is remembered.
 *
 * If your tested Camera2 test app already handles the HDMI source in a special way,
 * paste that part into openCamera() / startSession().
 */
class CameraPreview(private val activity: Activity, private val view: TextureView, private val surfaceView: SurfaceView) {

    private val manager = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val main = Handler(Looper.getMainLooper())
    // Opening and closing the camera runs on the camera thread (see onCameraThread), the callbacks and start/stop on the main thread: what they share is volatile.
    @Volatile private var thread: HandlerThread? = null
    @Volatile private var handler: Handler? = null
    @Volatile private var device: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    @Volatile private var running = false
    @Volatile private var stopping = false
    @Volatile private var restartAfterStop = false
    @Volatile private var bufW = 1920
    @Volatile private var bufH = 1080
    @Volatile private var opening = false

    /**
     * "Video latency lab": show the video on a SurfaceView, like the stock app, instead of the TextureView. The camera then
     * writes straight into a layer the display hardware composes, with no copy by the GPU. Chosen at the start of the video.
     */
    @Volatile private var useSurface = false
    @Volatile private var surfaceArmed = false

    @Volatile var lastFrameMs = 0L
        private set
    @Volatile private var message = tr("Starting...")

    /** The video recorder (Settings > Expert settings > Video recording): when it is on, the camera session gets its encoder as a second output. */
    var recorder: VideoRecorder? = null
    private var recorderFailed = false

    var rotation: Int = Prefs.rotation(activity)
        private set
    @Volatile var cameraId: String? = Prefs.cameraId(activity)
        private set

    /** false = fit (keep the picture's own shape); true = stretch to fill the view.
     *  Some HDMI sources arrive rotated AND stretched; turn the picture back with Rotate, then use Fill. */
    var fill: Boolean = Prefs.fill(activity)
        private set

    private val timing = TimingStats(5000)

    /** How the video is arriving, from the app's side: frame rate and the gaps between frames. */
    fun videoStats(): String {
        val s = synchronized(timing) { timing.summary(SystemClock.elapsedRealtime()) }
        return String.format(java.util.Locale.US, tr("Video: %.1f frames/s   gap between frames: 95%% under %d ms, worst %d ms (last 5 s)"),
            s.perSecond, s.p95Ms, s.maxMs)
    }

    private val retry = Runnable { if (running) onCameraThread { reopen() } }

    /**
     * Runs a step of opening or closing the camera on the camera thread. With no video signal the camera service can hold a call for seconds
     * (opening, listing the cameras, closing); on the main thread that froze the sticks, the cards and the clock until the signal came back.
     * The SurfaceView mode keeps the main thread, as it must touch the view.
     */
    private fun onCameraThread(block: () -> Unit) {
        val h = handler
        if (useSurface || h == null || Looper.myLooper() === h.looper) block()
        else h.post { if (running) block() }
    }

    init {
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (running && !useSurface) onCameraThread { openCamera() }
                applyTransform()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { applyTransform() }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                val now = SystemClock.elapsedRealtime()
                noteFrame(now)
            }
        }
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { if (running && useSurface) armSurface() }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                if (!running || !useSurface) return
                applyTransform()
                if (w == bufW && h == bufH && !surfaceArmed) {
                    surfaceArmed = true
                    openCamera()
                }
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) { if (useSurface) closeCamera() }
        })
    }

    private fun noteFrame(now: Long) {
        synchronized(timing) {
            if (lastFrameMs != 0L) timing.add(now, now - lastFrameMs)
            lastFrameMs = now
        }
    }

    /** Which view shows the video; called on the main thread before the camera is opened. */
    private fun applyMode() {
        val wanted = Prefs.bool(activity, "latSurface", false)
        useSurface = wanted
        surfaceView.visibility = if (wanted) android.view.View.VISIBLE else android.view.View.GONE
        view.visibility = if (wanted) android.view.View.GONE else android.view.View.VISIBLE
    }

    /** SurfaceView mode: the camera takes its size from the surface, so the surface is given the stream's size first. */
    private fun armSurface() {
        if (!running || !useSurface) return
        val holder = surfaceView.holder
        if (!holder.surface.isValid) return                    // surfaceCreated calls this again
        try {
            val id = chooseCameraId()
            if (id != null) chooseSize(id)
        } catch (e: Exception) { }
        val f = holder.surfaceFrame
        if (f.width() == bufW && f.height() == bufH) {
            if (!surfaceArmed) {
                surfaceArmed = true
                openCamera()
            }
        } else {
            holder.setFixedSize(bufW, bufH)                    // surfaceChanged opens the camera
        }
    }

    fun start() {
        if (stopping) {
            restartAfterStop = true
            return
        }
        if (running) return
        running = true
        thread = HandlerThread("camera").also { it.start() }
        handler = Handler(thread!!.looper)
        applyMode()
        if (useSurface) armSurface() else if (view.isAvailable) onCameraThread { openCamera() }
    }

    fun stop() {
        running = false
        main.removeCallbacks(retry)
        restartAfterStop = false                  // a stop during a shutdown cancels a start that was waiting for it
        if (stopping) return
        val cameraThread = thread
        val cameraHandler = handler
        if (cameraThread == null || cameraHandler == null) {
            closeCamera()
            return
        }
        stopping = true
        cameraHandler.post {
            closeCamera()
            cameraThread.quitSafely()
            main.post {
                if (thread === cameraThread) {
                    thread = null
                    handler = null
                }
                stopping = false
                if (restartAfterStop) {
                    restartAfterStop = false
                    start()
                }
            }
        }
    }

    /** One short line for the status bar shown when there is no video. */
    /** What the camera is doing or what is wrong, in words (shown on the no-video screen). */
    fun status(): String = message

    fun barText(): String = tr("Camera {0}  {1}x{2}  \u00B7  {3}", (cameraId ?: tr("Auto")), bufW, bufH, message)

    /** One line for the "NO VIDEO" panel. */
    fun statusLine(): String = tr("Camera {0}   buffer {1}x{2}   rotation {3} {4}   view {5}x{6}\n{7}", (cameraId ?: tr("Auto")), bufW, bufH, rotation, (if (fill) tr("Fill") else tr("Fit")), view.width, view.height, message) + (if (useSurface) "\n(SurfaceView)" else "")

    /** (id, description) of every camera Android shows. Pick the HDMI input here. */
    fun listCameras(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (id in manager.cameraIdList) {
            val c = manager.getCameraCharacteristics(id)
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_FRONT -> "front"
                CameraCharacteristics.LENS_FACING_BACK -> "back"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
                else -> "?"
            }
            val orient = c.get(CameraCharacteristics.SENSOR_ORIENTATION)
            out.add(Pair(id, tr("Camera {0}  ({1}, sensor {2} deg)", id, facing, orient)))
        }
        return out
    }

    fun select(id: String) {
        Prefs.setCameraId(activity, id)
        cameraId = id
        main.removeCallbacks(retry)
        onCameraThread {
            closeCamera()
            if (running) reopen()
        }
    }

    /** Open the camera again with the current settings (the video latency lab switches take effect this way). */
    fun restart() {
        main.removeCallbacks(retry)
        recorderFailed = false
        if (useSurface) closeCamera() else onCameraThread { closeCamera() }
        if (running) {
            applyMode()
            onCameraThread { reopen() }
        }
    }

    private fun reopen() {
        if (useSurface) armSurface() else openCamera()
    }

    fun toggleFill() {
        fill = !fill
        Prefs.setFill(activity, fill)
        applyTransform()
    }

    fun rotateNext() {
        rotation = (rotation + 90) % 360
        Prefs.setRotation(activity, rotation)
        applyTransform()
    }

    // ------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (!running || device != null || opening) return
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            message = tr("Camera permission needed")
            return
        }
        val id = chooseCameraId()
        if (id == null) {
            message = tr("No camera found - check the HDMI cable and the video receiver")
            scheduleRetry()
            return
        }
        try {
            chooseSize(id)
            message = tr("Opening camera {0}...", id)
            opening = true
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    opening = false
                    if (!running) {
                        d.close()
                        return
                    }
                    device = d
                    startSession(d)
                }
                override fun onDisconnected(d: CameraDevice) {
                    opening = false
                    d.close()
                    device = null
                    message = tr("Camera disconnected")
                    scheduleRetry()
                }
                override fun onError(d: CameraDevice, error: Int) {
                    opening = false
                    d.close()
                    device = null
                    message = tr("Camera error {0}", error)
                    scheduleRetry()
                }
            }, handler)
        } catch (e: Exception) {
            opening = false
            message = tr("Cannot open camera: {0}", e.message)
            scheduleRetry()
        }
    }

    private fun startSession(d: CameraDevice) {
        val surface: Surface
        if (useSurface) {
            surface = surfaceView.holder.surface
            if (!surface.isValid) {
                message = tr("No surface yet")
                scheduleRetry()
                return
            }
        } else {
            val st = view.surfaceTexture
            if (st == null) {
                message = tr("No surface yet")
                scheduleRetry()
                return
            }
            st.setDefaultBufferSize(bufW, bufH)
            surface = Surface(st)
        }
        val targets = ArrayList<Surface>()
        targets.add(surface)
        val rec = recorder
        val recSurface: Surface? = if (rec != null && Prefs.int(activity, "recMode", 0) != 0 && !recorderFailed) {
            rec.rotation = (rotation + Prefs.int(activity, "recTurn", 270)) % 360      // the file's turn tag: the screen turn plus the recording turn
            rec.prepare(bufW, bufH)
        } else null
        if (recSurface != null) targets.add(recSurface)
        try {
            val request = createRequest(d)
            for (t in targets) request.addTarget(t)
            d.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (!running) {
                        s.close()
                        return
                    }
                    session = s
                    try {
                        s.setRepeatingRequest(request.build(), if (useSurface) frameCounter else null, handler)
                        message = tr("Waiting for video...")
                    } catch (e: Exception) {
                        message = tr("Preview failed: {0}", e.message)
                        scheduleRetry()
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (recSurface != null) {                       // the camera does not take a second stream: carry on without recording
                        recorderFailed = true
                        message = tr("The camera cannot record while it shows the picture")
                    } else {
                        message = tr("Camera session failed")
                    }
                    scheduleRetry()
                }
            }, handler)
        } catch (e: Exception) {
            if (recSurface != null) recorderFailed = true
            message = tr("Session error: {0}", e.message)
            scheduleRetry()
        }
        main.post { applyTransform() }
    }

    /**
     * The capture request. The "video latency lab" switches in Settings > Video change it, to find out what the AX12's camera
     * pipeline spends time on. All three are off by default, so the normal behavior is the plain preview request.
     *  - latRecord: the video-recording preset (the stock app uses it) instead of the preview preset;
     *  - latQuiet: no noise reduction, no edge enhancement and no MediaTek 3D noise reduction (an HDMI picture is clean already);
     *  - lat720 (in chooseSize): a 1280x720 stream instead of 1920x1080.
     * A setting the camera does not accept is skipped, never an error.
     */
    /** A SurfaceView gives no "new frame" signal, so the camera's own frame start tells the app that video is arriving. */
    private val frameCounter = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
            noteFrame(SystemClock.elapsedRealtime())
        }
    }

    private fun createRequest(d: CameraDevice): android.hardware.camera2.CaptureRequest.Builder {
        val wantRecord = Prefs.bool(activity, "latRecord", false)
        val request = try {
            d.createCaptureRequest(if (wantRecord) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
        } catch (e: Exception) {
            d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        }
        if (Prefs.bool(activity, "latQuiet", false)) {
            try { request.set(android.hardware.camera2.CaptureRequest.NOISE_REDUCTION_MODE, android.hardware.camera2.CaptureRequest.NOISE_REDUCTION_MODE_OFF) } catch (e: Exception) { }
            try { request.set(android.hardware.camera2.CaptureRequest.EDGE_MODE, android.hardware.camera2.CaptureRequest.EDGE_MODE_OFF) } catch (e: Exception) { }
            try {
                val nr3d = android.hardware.camera2.CaptureRequest.Key<Int>("com.mediatek.nrfeature.3dnrmode", Int::class.javaObjectType)
                request.set(nr3d, 0)
            } catch (e: Exception) { }
        }
        return request
    }

    private fun chooseCameraId(): String? {
        val ids = manager.cameraIdList
        val saved = cameraId
        if (saved != null && ids.contains(saved)) return saved
        for (id in ids) {
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_EXTERNAL) return id
        }
        return if (ids.isNotEmpty()) ids[0] else null
    }

    private fun chooseSize(id: String) {
        val map = manager.getCameraCharacteristics(id)
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java)
        if (sizes != null && sizes.isNotEmpty()) {
            var best = sizes[0]
            var bestArea = -1L
            val maxW = if (Prefs.bool(activity, "lat720", false)) 1280 else 1920
            val maxH = if (Prefs.bool(activity, "lat720", false)) 720 else 1080
            for (s in sizes) {
                val area = s.width.toLong() * s.height
                if (s.width <= maxW && s.height <= maxH && area > bestArea) {
                    best = s
                    bestArea = area
                }
            }
            bufW = best.width
            bufH = best.height
        }
    }

    private fun scheduleRetry() {
        closeCamera()
        main.removeCallbacks(retry)
        main.postDelayed(retry, 2000)
    }

    private fun closeCamera() {
        surfaceArmed = false
        opening = false
        try { session?.close() } catch (e: Exception) { }
        session = null
        recorder?.release()
        try { device?.close() } catch (e: Exception) { }
        device = null
    }

    /** The SurfaceView version of the same: the view itself is sized, centred and turned (a SurfaceView has no texture matrix). */
    private fun applySurfaceLayout() {
        val parent = surfaceView.parent as? android.view.View ?: return
        val vw = parent.width.toFloat()
        val vh = parent.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val rot = ((rotation % 360) + 360) % 360
        val w: Float
        val h: Float
        if (fill) {
            if (rot % 180 == 0) { w = vw; h = vh } else { w = vh; h = vw }
        } else {
            val dispW = if (rot % 180 == 0) bufW.toFloat() else bufH.toFloat()
            val dispH = if (rot % 180 == 0) bufH.toFloat() else bufW.toFloat()
            val f = minOf(vw / dispW, vh / dispH)
            w = bufW * f
            h = bufH * f
        }
        val lp = FrameLayout.LayoutParams(w.toInt(), h.toInt(), Gravity.CENTER)
        if (surfaceView.layoutParams == null || surfaceView.layoutParams.width != lp.width || surfaceView.layoutParams.height != lp.height) {
            surfaceView.layoutParams = lp
        }
        surfaceView.rotation = rot.toFloat()
    }

    /** Rotate the picture, either fitted inside the view or stretched to fill it. */
    fun applyTransform() {
        if (useSurface) {
            applySurfaceLayout()
            return
        }
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val rot = ((rotation % 360) + 360) % 360
        val cx = vw / 2f
        val cy = vh / 2f
        val m = Matrix()
        if (fill) {
            // The texture is already stretched over the whole view. After a 90/270 turn it would sit
            // sideways, so swap the stretch first: the turned picture then fills the view exactly.
            if (rot % 180 == 0) m.setScale(1f, 1f, cx, cy) else m.setScale(vh / vw, vw / vh, cx, cy)
        } else {
            val dispW = if (rot % 180 == 0) bufW.toFloat() else bufH.toFloat()
            val dispH = if (rot % 180 == 0) bufH.toFloat() else bufW.toFloat()
            val f = minOf(vw / dispW, vh / dispH)
            // Undo the stretch of the texture, then turn about the centre.
            m.setScale(bufW * f / vw, bufH * f / vh, cx, cy)
        }
        m.postRotate(rot.toFloat(), cx, cy)
        view.setTransform(m)
    }
}
