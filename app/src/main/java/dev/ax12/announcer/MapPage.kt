// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.app.Activity
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Button
import android.widget.EditText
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
    private val buttonGroups = ArrayList<View>()                // the buttons that fade away after a few seconds
    private var lastTouchAt = SystemClock.elapsedRealtime()
    private var buttonsShown = true
    private val grip = object : View(activity) {                 // the corner that is dragged to resize the small window
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tri = Path()
        override fun onDraw(c: Canvas) {
            paint.color = 0xCCFFFFFF.toInt()
            tri.reset()
            tri.moveTo(width.toFloat(), 0f); tri.lineTo(width.toFloat(), height.toFloat()); tri.lineTo(0f, height.toFloat()); tri.close()
            c.drawPath(tri, paint)
        }
    }
    private var downX = 0f
    private var downY = 0f
    private var startLeft = 0
    private var startTop = 0
    private var startW = 0
    private var moved = false
    private var pinching = false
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
        t.textSize = 13f
        t.setTypeface(null, Typeface.BOLD)
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.minHeight = dp(SMALL_BUTTON_DP)
        t.setPadding(dp(12), 0, dp(12), 0)
        t.background = CardStyle.buttonBackground(density)
        t.isClickable = true
        t.setOnClickListener { poke(); click(t) }
        return t
    }

    private fun chip(t: TextView) {
        t.textSize = 14f
        t.setTextColor(Color.WHITE)
        t.setPadding(dp(12), dp(4), dp(12), dp(4))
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
        val gap = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).also { p -> p.rightMargin = dp(8) } }       // every button of a row gets an equal share, so no label is squeezed
        row1.addView(typeButton, gap())
        row1.addView(button(tr("Save this area for offline")) {
            Toasts.make(activity, tr("Saving the map of this area for use without a network..."), Toast.LENGTH_SHORT).show()
            map.saveArea { text -> Toasts.make(activity, text, Toast.LENGTH_LONG).show() }
        }, gap())
        row1.addView(button(tr("Download area...")) { openDownload() }, gap())
        val row2 = LinearLayout(activity)
        row2.orientation = LinearLayout.HORIZONTAL
        row2.addView(button(tr("Follow aircraft")) { map.followAircraft() }, gap())
        row2.addView(button(tr("Show home")) { map.showHome() }, gap())
        row2.addView(button(tr("Range rings")) { map.toggleRings() }, gap())
        val bottom = LinearLayout(activity)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.addView(row1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = dp(8) })
        bottom.addView(row2, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        buttonGroups.add(bottom)
        controls.addView(bottom, FrameLayout.LayoutParams(dp(BUTTONS_WIDTH_DP), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).also { it.leftMargin = dp(24); it.bottomMargin = dp(24) })

        val zoom = LinearLayout(activity)
        zoom.orientation = LinearLayout.VERTICAL
        val plus = button("+") { map.zoomBy(1.5) }
        plus.contentDescription = tr("Zoom in")
        val minus = button("-") { map.zoomBy(1.0 / 1.5) }
        minus.contentDescription = tr("Zoom out")
        zoom.addView(plus, LinearLayout.LayoutParams(dp(SMALL_BUTTON_DP), dp(SMALL_BUTTON_DP)).also { it.bottomMargin = dp(8) })
        zoom.addView(minus, LinearLayout.LayoutParams(dp(SMALL_BUTTON_DP), dp(SMALL_BUTTON_DP)))
        buttonGroups.add(zoom)
        controls.addView(zoom, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).also { it.rightMargin = dp(24); it.topMargin = dp(64) })       // below the MENU button
    }

    /** Adds the map and its buttons to the screen: the map just above the video, the buttons above everything of the video page. */
    fun attach() {
        frame.addView(map, 2, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        border.visibility = View.GONE
        border.isClickable = false
        border.background = GradientDrawable().also { it.setColor(Color.TRANSPARENT); it.setStroke((3f * density).toInt(), Color.WHITE) }
        frame.addView(border, FrameLayout.LayoutParams(dp(320), dp(180), Gravity.TOP or Gravity.START))
        grip.visibility = View.GONE
        grip.elevation = dp(6).toFloat()
        grip.setOnTouchListener { _, e -> resizeByGrip(e); true }
        frame.addView(grip, FrameLayout.LayoutParams(dp(GRIP_DP), dp(GRIP_DP), Gravity.TOP or Gravity.START))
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

    private var replaying = false
    private var focusBeforeReplay = true

    /**
     * A replay on this page: the map is the big picture and the live camera window is not shown (the footage of the flight, if there is any,
     * has its own window). The map and the video go back to what they were when the replay ends.
     */
    fun replayMode(on: Boolean) {
        if (on == replaying) return
        replaying = on
        if (on) { focusBeforeReplay = mapFocus; mapFocus = true } else { mapFocus = focusBeforeReplay }
        guarded { layout() }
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
            grip.visibility = View.GONE
            map.setOnTouchListener(null)
            restoreVideo()
            return
        }
        map.visibility = View.VISIBLE
        if (mapFocus) {
            map.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            map.elevation = 0f
            map.inset = false
            map.setOnClickListener(null)
            map.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) poke(); false }
            video.elevation = dp(4).toFloat()
            if (replaying) video.visibility = View.INVISIBLE else if (video.visibility == View.INVISIBLE) video.visibility = View.VISIBLE
            video.setOnTouchListener { _, e -> smallTouch(e) { swap(false) } }
            small = video
            smallAspect = 9f / 16f
            controls.visibility = View.VISIBLE
            poke()
        } else {
            restoreVideo()
            map.elevation = dp(4).toFloat()
            map.inset = true
            map.follow = true
            map.setOnClickListener(null)
            map.setOnTouchListener { _, e -> smallTouch(e) { swap(true) } }
            small = map
            smallAspect = 3f / 4f
            controls.visibility = View.GONE
        }
        placeSmall()
        border.elevation = dp(5).toFloat()
        border.visibility = if (replaying) View.GONE else View.VISIBLE
        grip.visibility = if (replaying) View.GONE else View.VISIBLE
    }

    private fun restoreVideo() {
        if (video.visibility == View.INVISIBLE) video.visibility = View.VISIBLE        // hidden only by a replay
        video.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        video.elevation = 0f
        border.visibility = View.GONE
        video.setOnClickListener(null)
        video.setOnTouchListener(null)
        video.isClickable = false
    }

    // ------------------------------------------------------------------ the small window: move it, make it bigger or smaller

    private var small: View? = null
    private var smallAspect = 9f / 16f

    private fun frameW(): Int = if (frame.width > 0) frame.width else activity.resources.displayMetrics.widthPixels
    private fun frameH(): Int = if (frame.height > 0) frame.height else activity.resources.displayMetrics.heightPixels

    private fun winWidth(): Int = (frameW() * Prefs.int(activity, "mapWinW", 25).coerceIn(10, 60) / 100f).toInt()

    /** Puts the small window (and its frame and corner) where the person left it; the first time it is in the bottom right corner. */
    private fun placeSmall() {
        val v = small ?: return
        val w = winWidth()
        val h = (w * smallAspect).toInt()
        val fx = Prefs.int(activity, "mapWinX", -1)
        val fy = Prefs.int(activity, "mapWinY", -1)
        val maxX = (frameW() - w).coerceAtLeast(0)
        val maxY = (frameH() - h).coerceAtLeast(0)
        val x = if (fx < 0) maxX - dp(24) else (frameW() * fx / 1000f).toInt()
        val y = if (fy < 0) maxY - dp(24) else (frameH() * fy / 1000f).toInt()
        setBox(v, x.coerceIn(0, maxX), y.coerceIn(0, maxY), w, h)
    }

    private fun setBox(v: View, x: Int, y: Int, w: Int, h: Int) {
        val lp = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.START)
        lp.leftMargin = x
        lp.topMargin = y
        v.layoutParams = lp
        border.layoutParams = FrameLayout.LayoutParams(lp)
        val g = FrameLayout.LayoutParams(dp(GRIP_DP), dp(GRIP_DP), Gravity.TOP or Gravity.START)
        g.leftMargin = x + w - dp(GRIP_DP)
        g.topMargin = y + h - dp(GRIP_DP)
        grip.layoutParams = g
    }

    private fun saveBox(x: Int, y: Int, w: Int) {
        Prefs.setInt(activity, "mapWinX", (x * 1000f / frameW()).toInt().coerceIn(0, 1000))
        Prefs.setInt(activity, "mapWinY", (y * 1000f / frameH()).toInt().coerceIn(0, 1000))
        Prefs.setInt(activity, "mapWinW", Math.round(w * 100f / frameW()).coerceIn(10, 60))
    }

    private val pinchSize = ScaleGestureDetector(activity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { pinching = true; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            resizeTo((winWidth() * d.scaleFactor).toInt())
            return true
        }
    })

    private fun resizeTo(widthPx: Int) {
        val v = small ?: return
        val lp = v.layoutParams as? FrameLayout.LayoutParams ?: return
        val w = widthPx.coerceIn((frameW() * 0.10f).toInt(), (frameW() * 0.60f).toInt())
        val h = (w * smallAspect).toInt()
        val x = lp.leftMargin.coerceIn(0, (frameW() - w).coerceAtLeast(0))
        val y = lp.topMargin.coerceIn(0, (frameH() - h).coerceAtLeast(0))
        setBox(v, x, y, w, h)
        saveBox(x, y, w)
    }

    /** A finger on the small window: a tap swaps, a drag moves it, two fingers resize it. */
    private fun smallTouch(e: MotionEvent, onTap: () -> Unit): Boolean {
        val v = small ?: return false
        val lp = v.layoutParams as? FrameLayout.LayoutParams ?: return false
        pinchSize.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startLeft = lp.leftMargin; startTop = lp.topMargin; moved = false; pinching = false }
            MotionEvent.ACTION_MOVE -> if (!pinching && e.pointerCount == 1) {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (moved || Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                    moved = true
                    val x = (startLeft + dx).toInt().coerceIn(0, (frameW() - lp.width).coerceAtLeast(0))
                    val y = (startTop + dy).toInt().coerceIn(0, (frameH() - lp.height).coerceAtLeast(0))
                    setBox(v, x, y, lp.width, lp.height)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (pinching) { /* the size is already saved */ }
                else if (moved) {
                    val l = v.layoutParams as FrameLayout.LayoutParams
                    saveBox(l.leftMargin, l.topMargin, l.width)
                } else onTap()
                pinching = false
            }
        }
        return true
    }

    private fun resizeByGrip(e: MotionEvent) {
        val v = small ?: return
        val lp = v.layoutParams as? FrameLayout.LayoutParams ?: return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; startW = lp.width }
            MotionEvent.ACTION_MOVE -> resizeTo(startW + (e.rawX - downX).toInt())
        }
    }

    // ------------------------------------------------------------------ the buttons fade away after five seconds

    /** A touch of the map or a button: the buttons are there, and stay for five more seconds. */
    private fun poke() {
        lastTouchAt = SystemClock.elapsedRealtime()
        if (!buttonsShown) {
            buttonsShown = true
            for (g in buttonGroups) g.visibility = View.VISIBLE
        }
    }

    /** Called on every tick of the screen: redraws the map about ten times a second and refreshes the two chips. */
    fun update(fs: FlightStats, numbers: Map<String, Double>) {
        if (!isShowing) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastUpdate < 100) return
        lastUpdate = now
        if (mapFocus && buttonsShown && now - lastTouchAt > BUTTONS_SECONDS * 1000L) {
            buttonsShown = false
            for (g in buttonGroups) g.visibility = View.GONE
        }
        guarded {
            map.bind(fs)
            map.feed(numbers)
            if (!map.placeKnown()) {
                val a = MapDownload.parseCoordinates(Prefs.string(activity, "mapArea", ""))
                if (a != null) map.goTo(a[0], a[1], true)           // no GPS position: show the area downloaded last
            }
            map.invalidate()
            if (mapFocus) {
                val d = fs.distanceNow()
                val h = fs.heightNow()
                homeChip.text = tr("Home {0} m", if (d.isNaN()) "-" else Math.round(d).toString())
                heightChip.text = tr("Height {0} m", if (h.isNaN()) "-" else Math.round(h).toString())
            }
        }
    }

    /**
     * The dialog for fetching a map area before the flight: a centre (typed or taken from the map), a radius and the sharpest zoom, with the number
     * of tiles and the size shown before anything is downloaded.
     */
    fun openDownload() {
        val pad = dp(16)
        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, dp(8), pad, 0)
        val label = { t: String -> TextView(activity).also { v -> v.text = t; v.textSize = 14f; v.setPadding(0, dp(8), 0, 0) } }
        val field = { hint: String, text: String, type: Int -> EditText(activity).also { e -> e.setText(text); e.hint = hint; e.inputType = type; e.setSingleLine(true) } }
        val here = map.centerLatLon()
        val typeNow = map.mapType()
        val top = MapTiles.maxZoomOf(typeNow)
        val center = field("36.8121, 34.6415", if (here != null) MapDownload.coordinatesText(here[0], here[1]) else "", android.text.InputType.TYPE_CLASS_TEXT)
        val radius = field("2", "2", android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val zoom = field(MapDownload.DEFAULT_MAX_ZOOM.toString(), Math.min(MapDownload.DEFAULT_MAX_ZOOM, top).toString(), android.text.InputType.TYPE_CLASS_NUMBER)
        val info = TextView(activity)
        info.textSize = 15f
        info.setPadding(0, dp(12), 0, dp(4))
        val useMap = Button(activity)
        useMap.text = tr("Use the map center")
        useMap.setOnClickListener {
            val c = map.centerLatLon()
            if (c == null) Toasts.make(activity, tr("No GPS position yet"), Toast.LENGTH_SHORT).show()
            else center.setText(MapDownload.coordinatesText(c[0], c[1]))
        }
        box.addView(label(tr("Center (latitude, longitude)")))
        box.addView(center)
        box.addView(useMap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(6) })
        box.addView(label(tr("Radius (km, 0.2 to 10)")))
        box.addView(radius)
        box.addView(label(tr("Most detail (zoom {0} to {1})", MapDownload.MIN_ZOOM, Math.max(MapDownload.MIN_ZOOM, top))))
        box.addView(zoom)
        box.addView(info)

        // what the three boxes say, or null with the reason in the info line
        fun plan(): MapDownload.Plan? {
            val c = MapDownload.parseCoordinates(center.text.toString())
            val r = MapDownload.parseRadiusKm(radius.text.toString())
            if (c == null) { info.text = tr("Type the center as latitude, longitude, for example 36.8121, 34.6415"); return null }
            if (r.isNaN()) { info.text = tr("The radius must be between 0.2 and 10 km"); return null }
            val p = MapDownload.plan(c[0], c[1], r, MapDownload.parseMaxZoom(zoom.text.toString(), top), typeNow)
            info.text = if (p.tooBig) tr("Too many tiles ({0}, the most is {1}): use a smaller radius or less detail", p.total, MapDownload.MAX_TILES)
                        else tr("About {0} tiles, {1}", p.total, MapDownload.sizeText(p.estimatedBytes))
            return if (p.tooBig) null else p
        }
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { plan() }
        }
        center.addTextChangedListener(watcher)
        radius.addTextChangedListener(watcher)
        zoom.addTextChangedListener(watcher)
        plan()

        val sv = android.widget.ScrollView(activity)
        sv.addView(box)
        val dlg = Sunlight.builder(activity)
            .setTitle(tr("Download a map area"))
            .setView(sv)
            .setNegativeButton(tr("Cancel"), null)
            .setPositiveButton(tr("Download"), null)
            .setNeutralButton(tr("Show on the map"), null)
            .create()
        Immersive.show(dlg)
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val p = plan()
            if (p == null) { Toasts.make(activity, info.text.toString(), Toast.LENGTH_LONG).show(); return@setOnClickListener }
            val c = MapDownload.parseCoordinates(center.text.toString())!!
            dlg.dismiss()
            runDownload(p, c)
        }
        dlg.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val c = MapDownload.parseCoordinates(center.text.toString())
            if (c == null) { Toasts.make(activity, tr("Type the center as latitude, longitude, for example 36.8121, 34.6415"), Toast.LENGTH_LONG).show(); return@setOnClickListener }
            Prefs.setString(activity, "mapArea", MapDownload.coordinatesText(c[0], c[1]))
            dlg.dismiss()
            map.goTo(c[0], c[1])
        }
    }

    private fun runDownload(p: MapDownload.Plan, center: DoubleArray) {
        val dlg = Sunlight.builder(activity)
            .setTitle(tr("Downloading the map"))
            .setMessage(tr("{0} of {1} tiles", 0, p.total))
            .setCancelable(false)
            .setNegativeButton(tr("Cancel"), null)
            .create()
        Immersive.show(dlg)
        dlg.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener { map.cancelDownload(); it.isEnabled = false }
        map.downloadTiles(p.tiles, { n, total -> dlg.setMessage(tr("{0} of {1} tiles", n, total)) }) { text ->
            dlg.dismiss()
            Prefs.setString(activity, "mapArea", MapDownload.coordinatesText(center[0], center[1]))      // the map goes to this area when there is no GPS position
            map.goTo(center[0], center[1])
            Toasts.make(activity, text, Toast.LENGTH_LONG).show()
        }
    }

    fun close() { map.close() }

    private companion object {
        const val SMALL_BUTTON_DP = 40       // the buttons of the map are smaller than the 48 dp of the rest: they sit on the map and fade away
        const val GRIP_DP = 28
        const val BUTTONS_WIDTH_DP = 480     // the two rows of buttons have this width, which stays left of the small window in its usual place
        const val BUTTONS_SECONDS = 5
    }
}
