// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The third page: the live map and the video together. One of them fills the screen and the other is a small window; a tap on the small
 * window swaps them. The video is the same camera view the video page uses (it is only resized), so the camera is never restarted by a swap.
 * With the map large there are buttons for the kind of map, saving the area for use without a network, following the aircraft, home,
 * range rings and zoom; with the video large the map is a small north-up window that follows the aircraft.
 */
class MapPage(private val activity: Activity, private val frame: FrameLayout, private val video: View, userAgent: String, private val onFocus: (Boolean) -> Unit, private val onFail: (Throwable) -> Unit) {
    val map = LiveMapView(activity, userAgent)
    private val controls = FrameLayout(activity)
    private val border = View(activity)                      // the white frame round the small video (a TextureView cannot show a foreground)
    private val homeChip = TextView(activity)
    private val heightChip = TextView(activity)
    private val typeButton: TextView
    private val density = activity.resources.displayMetrics.density
    private var shown = false
    private var suspended = false
    private var lastUpdate = 0L

    /** true: the map fills the screen and the video is the small window. */
    var mapFocus = true
        private set

    val isShowing: Boolean get() = shown && !suspended

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private fun button(text: String, click: (TextView) -> Unit): TextView {
        val t = TextView(activity)
        t.text = text
        t.textSize = 16f
        t.setTypeface(null, Typeface.BOLD)
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.minHeight = dp(CardStyle.MIN_TOUCH_DP)
        t.setPadding(dp(16), 0, dp(16), 0)
        t.background = CardStyle.buttonBackground(density)
        t.isClickable = true
        t.setOnClickListener { click(t) }
        return t
    }

    private fun chip(t: TextView) {
        t.textSize = 16f
        t.setTextColor(Color.WHITE)
        t.setPadding(dp(16), dp(8), dp(16), dp(8))
        t.background = CardStyle.panelBackground(density, 0xD90A0E12.toInt(), solid = true)
    }

    init {
        map.onError = { e -> onFail(e) }
        map.visibility = View.GONE
        map.bind(FlightStats())
        controls.visibility = View.GONE

        chip(homeChip)
        chip(heightChip)
        val chips = LinearLayout(activity)
        chips.orientation = LinearLayout.HORIZONTAL
        chips.addView(homeChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.rightMargin = dp(12) })
        chips.addView(heightChip)
        controls.addView(chips, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).also { it.leftMargin = dp(24); it.topMargin = dp(24) })

        typeButton = button(map.typeName()) { it.text = map.cycleType() }
        val row1 = LinearLayout(activity)
        row1.orientation = LinearLayout.HORIZONTAL
        val gap = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { p -> p.rightMargin = dp(8) } }
        row1.addView(typeButton, gap())
        row1.addView(button(tr("Save this area for offline")) {
            Toasts.make(activity, tr("Saving the map of this area for use without a network..."), Toast.LENGTH_SHORT).show()
            map.saveArea { text -> Toasts.make(activity, text, Toast.LENGTH_LONG).show() }
        }, gap())
        val row2 = LinearLayout(activity)
        row2.orientation = LinearLayout.HORIZONTAL
        row2.addView(button(tr("Follow aircraft")) { map.followAircraft() }, gap())
        row2.addView(button(tr("Show home")) { map.showHome() }, gap())
        row2.addView(button(tr("Range rings")) { map.toggleRings() }, gap())
        val bottom = LinearLayout(activity)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.addView(row1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = dp(8) })
        bottom.addView(row2)
        controls.addView(bottom, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).also { it.leftMargin = dp(24); it.bottomMargin = dp(24) })

        val zoom = LinearLayout(activity)
        zoom.orientation = LinearLayout.VERTICAL
        val plus = button("+") { map.zoomBy(1.5) }
        plus.contentDescription = tr("Zoom in")
        val minus = button("-") { map.zoomBy(1.0 / 1.5) }
        minus.contentDescription = tr("Zoom out")
        zoom.addView(plus, LinearLayout.LayoutParams(dp(CardStyle.MIN_TOUCH_DP), dp(CardStyle.MIN_TOUCH_DP)).also { it.bottomMargin = dp(8) })
        zoom.addView(minus, LinearLayout.LayoutParams(dp(CardStyle.MIN_TOUCH_DP), dp(CardStyle.MIN_TOUCH_DP)))
        controls.addView(zoom, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).also { it.rightMargin = dp(24); it.topMargin = dp(72) })
    }

    /** Adds the map and its buttons to the screen: the map just above the video, the buttons above everything of the video page. */
    fun attach() {
        frame.addView(map, 2, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        border.visibility = View.GONE
        border.isClickable = false
        border.background = GradientDrawable().also { it.setColor(Color.TRANSPARENT); it.setStroke((3f * density).toInt(), Color.WHITE) }
        frame.addView(border, FrameLayout.LayoutParams(dp(320), dp(180), Gravity.BOTTOM or Gravity.END))
        frame.addView(controls, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    fun show(mapFocusOn: Boolean) {
        shown = true
        mapFocus = mapFocusOn
        guarded { layout() }
    }

    fun hide() {
        shown = false
        try { layout() } catch (e: Throwable) { }              // leaving the page must never fail loudly
    }

    private fun guarded(block: () -> Unit) {
        try { block() } catch (e: Throwable) { onFail(e) }
    }

    /** A replay covers the screen: the page steps aside and comes back when the replay ends. */
    fun suspend(on: Boolean) {
        suspended = on
        guarded { layout() }
    }

    private fun swap(toMap: Boolean) {
        mapFocus = toMap
        Prefs.setBool(activity, "mapFocus", toMap)
        guarded { layout() }
        onFocus(toMap)
    }

    private fun layout() {
        val active = shown && !suspended
        if (!active) {
            map.visibility = View.GONE
            controls.visibility = View.GONE
            restoreVideo()
            return
        }
        map.visibility = View.VISIBLE
        if (mapFocus) {
            map.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            map.elevation = 0f
            map.inset = false
            map.setOnClickListener(null)
            val lp = FrameLayout.LayoutParams(dp(320), dp(180), Gravity.BOTTOM or Gravity.END)
            lp.rightMargin = dp(24)
            lp.bottomMargin = dp(24)
            video.layoutParams = lp
            video.elevation = dp(4).toFloat()
            border.layoutParams = FrameLayout.LayoutParams(lp).also { it.gravity = Gravity.BOTTOM or Gravity.END }
            border.elevation = dp(5).toFloat()
            border.visibility = View.VISIBLE
            video.setOnClickListener { swap(false) }
            controls.visibility = View.VISIBLE
        } else {
            restoreVideo()
            val lp = FrameLayout.LayoutParams(dp(260), dp(260), Gravity.BOTTOM or Gravity.START)
            lp.leftMargin = dp(24)
            lp.bottomMargin = dp(24)
            map.layoutParams = lp
            map.elevation = dp(4).toFloat()
            map.inset = true
            map.follow = true
            map.setOnClickListener { swap(true) }
            controls.visibility = View.GONE
        }
    }

    private fun restoreVideo() {
        video.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        video.elevation = 0f
        border.visibility = View.GONE
        video.setOnClickListener(null)
        video.isClickable = false
    }

    /** Called on every tick of the screen: redraws the map about ten times a second and refreshes the two chips. */
    fun update(fs: FlightStats) {
        if (!isShowing) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastUpdate < 100) return
        lastUpdate = now
        guarded {
            map.bind(fs)
            map.invalidate()
            if (mapFocus) {
                val d = fs.distanceNow()
                val h = fs.heightNow()
                homeChip.text = tr("Home {0} m", if (d.isNaN()) "-" else Math.round(d).toString())
                heightChip.text = tr("Height {0} m", if (h.isNaN()) "-" else Math.round(h).toString())
            }
        }
    }

    fun close() { map.close() }
}
