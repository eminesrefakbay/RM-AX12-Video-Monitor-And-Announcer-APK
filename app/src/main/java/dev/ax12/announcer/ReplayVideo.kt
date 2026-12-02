// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.app.Activity
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * A small window over the 3D replay that plays the recorded video of the flight, kept in step with the replay: it follows play, pause,
 * seeking and the replay speed. The window can be dragged, made bigger or smaller, and the video can be nudged a tenth of a second
 * earlier or later (the nudge is remembered), because the clock of the recording and the clock of the log are not exactly the same.
 */
class ReplayVideo(private val activity: Activity) {
    val window = FrameLayout(activity)
    private val texture = TextureView(activity)
    private val blank = TextView(activity)
    private val bar = LinearLayout(activity)
    private val nudgeText = TextView(activity)
    private val density = activity.resources.displayMetrics.density

    private var player: MediaPlayer? = null
    private var prepared = false
    private var surface: Surface? = null
    private var offsetMs = 0L                       // video time = replay time + offsetMs + the nudge
    private var durationMs = 0L
    private var nudgeMs = 0L
    private var sizeIndex = 0
    private var lastSeekAt = 0L
    private var lastSpeed = 1.0
    private var speedOk = true
    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f

    val isShowing: Boolean get() = window.visibility == View.VISIBLE

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    init {
        window.visibility = View.GONE
        window.elevation = dp(8).toFloat()
        window.background = CardStyle.panelBackground(density, 0xFF000000.toInt(), solid = true)

        window.addView(texture, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).also { it.bottomMargin = dp(CardStyle.MIN_TOUCH_DP) })
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                surface = Surface(st)
                try { player?.setSurface(surface) } catch (e: Exception) { }
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                try { player?.setSurface(null) } catch (e: Exception) { }
                try { surface?.release() } catch (e: Exception) { }
                surface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }

        blank.text = tr("No footage at this moment")
        blank.setTextColor(0xFFB0BEC5.toInt())
        blank.textSize = 12f
        blank.gravity = Gravity.CENTER
        blank.setBackgroundColor(0xFF10161C.toInt())
        blank.visibility = View.GONE
        window.addView(blank, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).also { it.bottomMargin = dp(CardStyle.MIN_TOUCH_DP) })

        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(0xFF1A232C.toInt())
        bar.addView(button(tr("Footage")) { cycleSize() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        bar.addView(button("-0.1 s") { nudge(-100) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        nudgeText.setTextColor(Color.WHITE)
        nudgeText.textSize = 12f
        nudgeText.gravity = Gravity.CENTER
        bar.addView(nudgeText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        bar.addView(button("+0.1 s") { nudge(100) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        window.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(CardStyle.MIN_TOUCH_DP), Gravity.BOTTOM))

        // drag the window by the picture
        texture.setOnTouchListener { _, e -> drag(e); true }
        blank.setOnTouchListener { _, e -> drag(e); true }
    }

    private fun button(text: String, click: () -> Unit): TextView {
        val t = TextView(activity)
        t.text = text
        t.setTextColor(Color.WHITE)
        t.textSize = 12f
        t.setTypeface(null, Typeface.BOLD)
        t.gravity = Gravity.CENTER
        t.isClickable = true
        t.setOnClickListener { click() }
        return t
    }

    private fun drag(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = window.translationX; startY = window.translationY }
            MotionEvent.ACTION_MOVE -> {
                window.translationX = startX + (e.rawX - downX)
                window.translationY = startY + (e.rawY - downY)
            }
        }
    }

    fun attach(frame: FrameLayout) {
        val lp = FrameLayout.LayoutParams(dp(SIZES[0]), dp(SIZES[0] * 9 / 16) + dp(CardStyle.MIN_TOUCH_DP), Gravity.TOP or Gravity.START)
        lp.leftMargin = dp(12)
        lp.topMargin = dp(56)
        frame.addView(window, lp)
    }

    private fun cycleSize() {
        sizeIndex = (sizeIndex + 1) % SIZES.size
        val lp = window.layoutParams
        lp.width = dp(SIZES[sizeIndex])
        lp.height = dp(SIZES[sizeIndex] * 9 / 16) + dp(CardStyle.MIN_TOUCH_DP)
        window.layoutParams = lp
    }

    private fun nudge(deltaMs: Long) {
        nudgeMs = (nudgeMs + deltaMs).coerceIn(-5000L, 5000L)
        Prefs.setInt(activity, "videoSyncMs", nudgeMs.toInt())
        showNudge()
        lastSeekAt = 0L                                   // the next step seeks at once
    }

    private fun showNudge() {
        nudgeText.text = String.format(Locale.US, "%+.1f s", nudgeMs / 1000.0)
    }

    /** Opens a video; the replay position plus [offset] (milliseconds) is where to look in it. */
    fun bind(file: File, offset: Long) {
        unbind()
        offsetMs = offset
        nudgeMs = Prefs.int(activity, "videoSyncMs", 0).toLong().coerceIn(-5000L, 5000L)
        showNudge()
        try {
            val mp = MediaPlayer()
            player = mp
            mp.setDataSource(file.absolutePath)
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener {
                prepared = true
                durationMs = mp.duration.toLong()
            }
            mp.setOnErrorListener { _, _, _ -> unbind(); true }
            mp.setOnCompletionListener { }
            surface?.let { mp.setSurface(it) }
            mp.prepareAsync()
            window.visibility = View.VISIBLE
        } catch (e: Exception) {
            unbind()
        }
    }

    fun unbind() {
        prepared = false
        speedOk = true
        lastSpeed = 1.0
        val mp = player
        player = null
        window.visibility = View.GONE
        blank.visibility = View.GONE
        if (mp != null) {
            try { mp.setOnPreparedListener(null); mp.setOnErrorListener(null) } catch (e: Exception) { }
            try { mp.release() } catch (e: Exception) { }
        }
    }

    private fun seekTo(mp: MediaPlayer, ms: Long) {
        lastSeekAt = SystemClock.elapsedRealtime()
        try {
            if (Build.VERSION.SDK_INT >= 26) mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST) else mp.seekTo(ms.toInt())
        } catch (e: Exception) { }
    }

    /** Called on every step of the replay: keeps the video at the replay's position, playing or paused, at the replay's speed. */
    fun sync(positionMs: Long, playing: Boolean, speed: Double) {
        val mp = player ?: return
        if (!prepared) return
        val target = positionMs + offsetMs + nudgeMs
        try {
            if (target < 0 || target > durationMs) {
                if (mp.isPlaying) mp.pause()
                blank.visibility = View.VISIBLE
                return
            }
            blank.visibility = View.GONE
            val now = SystemClock.elapsedRealtime()
            val cur = mp.currentPosition.toLong()
            if (playing && speedOk) {
                if (speed != lastSpeed || !mp.isPlaying) {
                    if (Build.VERSION.SDK_INT >= 23) {
                        try { mp.playbackParams = PlaybackParams().setSpeed(speed.toFloat()) } catch (e: Exception) { speedOk = false }
                    } else if (speed != 1.0) speedOk = false
                    lastSpeed = speed
                }
                if (speedOk && !mp.isPlaying) mp.start()
                if (speedOk && Math.abs(cur - target) > 300 && now - lastSeekAt > 400) seekTo(mp, target)
            } else {
                // paused, or a speed this phone's player cannot play: show the picture of each moment by seeking
                if (mp.isPlaying) mp.pause()
                if (Math.abs(cur - target) > 40 && now - lastSeekAt > 120) seekTo(mp, target)
            }
        } catch (e: Exception) { }
    }

    private companion object {
        val SIZES = intArrayOf(280, 480, 160)         // dp wide: small, large, tiny
    }
}
