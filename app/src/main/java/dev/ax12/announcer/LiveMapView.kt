// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The live map: a flat top-down map (north up) with the home point, the track flown, the aircraft and range rings, drawn from the flight statistics
 * (the same home point and track as the radar card). Map tiles come from the cache folder the replay map also uses, and from the tile server for
 * what is missing; [saveArea] fetches the tiles around the view in advance, so the map works at a field without a network. It is drawn in two
 * sizes: the whole page, which can be dragged and zoomed, and a small window, which only takes a tap.
 */
class LiveMapView(context: Context, private val userAgent: String) : View(context) {
    private var stats: FlightStats? = null
    private var type = 0
    private var template = MapTiles.DEFAULT_URL
    private var credit = MapTiles.DEFAULT_ATTRIBUTION

    /** true: the view follows the aircraft; false: it stays where it was dragged to. */
    var follow = true
    /** true: the small window (no dragging, no credit line, a border). */
    var inset = false
        set(v) { field = v; invalidate() }

    private var cx = 0.0                       // the centre of the view, in metres east and north of home
    private var cy = 0.0
    private var scale = 0.4                    // pixels per metre
    private var rings = true

    @Volatile var saving = false
        private set

    private val dir = File(context.applicationContext.cacheDir, "maptiles")
    private val memory = LruCache<String, Bitmap>(80)
    private val pending = HashSet<String>()
    private val failed = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "live-map-tiles").also { it.isDaemon = true } }
    private val saver = Executors.newSingleThreadExecutor { r -> Thread(r, "live-map-save").also { it.isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private val ground = Paint()
    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val homePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val planePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint()
    private val path = Path()
    private val rect = RectF()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapUp(e: MotionEvent): Boolean { performClick(); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (inset) return false
            follow = false
            cx += dx / scale
            cy -= dy / scale
            invalidate()
            return true
        }
    })
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (inset) return false
            scale = (scale * d.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
            invalidate()
            return true
        }
    })

    init {
        ground.color = 0xFF1B2620.toInt()
        ringPaint.style = Paint.Style.STROKE
        ringPaint.color = 0x804FC3F7.toInt()
        ringPaint.strokeWidth = 2f * density
        ringPaint.pathEffect = DashPathEffect(floatArrayOf(8f * density, 8f * density), 0f)
        trailPaint.style = Paint.Style.STROKE
        trailPaint.color = 0xFFFFB300.toInt()
        trailPaint.strokeWidth = 4f * density
        trailPaint.strokeJoin = Paint.Join.ROUND
        trailPaint.strokeCap = Paint.Cap.ROUND
        linePaint.style = Paint.Style.STROKE
        linePaint.color = 0x99FFFFFF.toInt()
        linePaint.strokeWidth = 2f * density
        linePaint.pathEffect = DashPathEffect(floatArrayOf(4f * density, 8f * density), 0f)
        homePaint.style = Paint.Style.FILL
        planePaint.style = Paint.Style.FILL
        textPaint.color = Color.WHITE
        textPaint.textAlign = Paint.Align.CENTER
        shade.color = 0xB30A0E12.toInt()
        isClickable = true
        reloadSource()
    }

    fun bind(fs: FlightStats) { stats = fs }

    // Before arming the flight statistics have no home point, but the map should work as soon as the telemetry has a GPS fix: the first fix
    // is then the reference of the map and the aircraft is drawn on it (no home, rings or track until the flight starts).
    private var preSet = false
    private var preLat = 0.0
    private var preLon = 0.0
    private var preE = 0.0
    private var preN = 0.0
    private var preHeading = Double.NaN

    /** The telemetry of this moment (gps_lat, gps_lon, sats, yaw, gps_heading). Called from the page about ten times a second. */
    fun feed(v: Map<String, Double>) {
        val lat = v["gps_lat"]
        val lon = v["gps_lon"]
        val sats = v["sats"]
        val fix = lat != null && lon != null && (sats == null || sats >= 5) && !(lat == 0.0 && lon == 0.0)
        if (!fix) return
        if (!preSet && autoBrowse) { autoBrowse = false; follow = true }
        if (!preSet || Math.hypot(MapTiles.eastM(preLat, preLon, lon!!), MapTiles.northM(preLat, lat!!)) > 20000.0) {
            preSet = true
            preLat = lat!!
            preLon = lon!!
        }
        preE = MapTiles.eastM(preLat, preLon, lon!!)
        preN = MapTiles.northM(preLat, lat!!)
        val yaw = v["yaw"]
        val course = v["gps_heading"]
        preHeading = if (yaw != null) ((yaw % 360) + 360) % 360 else course ?: preHeading
    }

    private fun homed(): Boolean = stats?.hasHome() == true

    // Looking at a place without any GPS position (a downloaded area, a typed position): the map then uses that place as its reference and draws no aircraft.
    private var browseSet = false
    private var autoBrowse = false             // the place was chosen by the app (the last downloaded area), so the first GPS fix takes the view over
    private var browseLat = 0.0
    private var browseLon = 0.0
    // the reference the view centre (cx, cy) is measured from; when the reference changes (a fix arrives, the flight starts) the centre is converted
    private var anchorSet = false
    private var anchorLat = 0.0
    private var anchorLon = 0.0

    private fun hasPlace(): Boolean = homed() || preSet || browseSet

    private fun refLat(): Double = if (homed()) stats!!.homeLat() else if (preSet) preLat else browseLat
    private fun refLon(): Double = if (homed()) stats!!.homeLon() else if (preSet) preLon else browseLon

    /** Keeps the view where it is on the ground when the reference point changes. */
    private fun rebase() {
        if (!hasPlace()) return
        val lat = refLat()
        val lon = refLon()
        if (anchorSet && (anchorLat != lat || anchorLon != lon)) {
            val cLat = latOf(cy, anchorLat)
            val cLon = lonOf(cx, anchorLat, anchorLon)
            cx = MapTiles.eastM(lat, lon, cLon)
            cy = MapTiles.northM(lat, cLat)
        }
        anchorSet = true
        anchorLat = lat
        anchorLon = lon
    }

    /** Moves the view to a position and stops following the aircraft. Works without a GPS position: the map then shows that place by itself. */
    fun goTo(lat: Double, lon: Double, automatic: Boolean = false) {
        if (automatic) autoBrowse = true else autoBrowse = false
        if (!hasPlace()) { browseSet = true; browseLat = lat; browseLon = lon; anchorSet = false }
        rebase()
        cx = MapTiles.eastM(refLat(), refLon(), lon)
        cy = MapTiles.northM(refLat(), lat)
        follow = false
        invalidate()
    }

    /** true when the map shows a place but the aircraft has no position (so there is nothing to follow). */
    /** true when the map has a place to show (an aircraft position or a chosen area). */
    fun placeKnown(): Boolean = hasPlace()

    fun browsing(): Boolean = browseSet && !homed() && !preSet

    /** Reads the kind of map from Settings > Overlays/Replay map (the same choice the 3D replay uses). */
    fun reloadSource() {
        type = MapTiles.effectiveType(Prefs.int(context, "mapType", 0), Prefs.string(context, "mapUrl", ""))
        template = MapTiles.templateFor(type, Prefs.string(context, "mapUrl", ""))
        credit = MapTiles.creditFor(type, Prefs.string(context, "mapUrl", ""), Prefs.string(context, "mapCredit", ""))
        synchronized(this) { failed.clear() }
        invalidate()
    }

    /** Street, satellite, terrain (and the custom address when there is one), in turn. Returns the name of the new one. */
    fun cycleType(): String {
        val custom = MapTiles.validTemplate(Prefs.string(context, "mapUrl", ""))
        val next = (type + 1) % (if (custom) MapTiles.TYPES else MapTiles.TYPES - 1)
        Prefs.setInt(context, "mapType", next)
        reloadSource()
        return typeName()
    }

    fun typeName(): String = when (type) {
        MapTiles.SATELLITE -> tr("Satellite")
        MapTiles.TERRAIN -> tr("Terrain")
        MapTiles.CUSTOM -> tr("Custom map")
        else -> tr("Street")
    }

    fun zoomBy(factor: Double) { scale = (scale * factor).coerceIn(MIN_SCALE, MAX_SCALE); invalidate() }

    fun followAircraft() { follow = true; invalidate() }

    /** Centres on the home point and stops following. */
    fun showHome() { if (!homed()) { follow = true } else { follow = false; cx = 0.0; cy = 0.0 }; invalidate() }

    fun toggleRings(): Boolean { rings = !rings; invalidate(); return rings }

    fun close() {
        pool.shutdownNow()
        saver.shutdownNow()
        memory.evictAll()
    }

    // ------------------------------------------------------------------ tiles

    private fun key(t: MapTiles.Tile): String = template + "|" + t.z + "/" + t.x + "/" + t.y

    private fun tileBitmap(t: MapTiles.Tile): Bitmap? {
        val k = key(t)
        val b = memory.get(k)
        if (b != null) return b
        val tpl = template
        synchronized(this) {
            if (failed.contains(k) || pending.contains(k)) return null
            pending.add(k)
        }
        try {
            pool.execute {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    val f = File(dir, MapTiles.cachePath(tpl, t))
                    if (!f.exists() && !fetch(MapTiles.url(tpl, t), f)) {
                        synchronized(this) { failed.add(k) }
                    } else {
                        val o = BitmapFactory.Options()
                        o.inPreferredConfig = Bitmap.Config.RGB_565
                        val bmp = BitmapFactory.decodeFile(f.path, o)
                        if (bmp == null) { f.delete(); synchronized(this) { failed.add(k) } }
                        else { f.setLastModified(System.currentTimeMillis()); memory.put(k, bmp); postInvalidate() }
                    }
                } catch (e: Throwable) {
                    synchronized(this) { failed.add(k) }
                } finally {
                    synchronized(this) { pending.remove(k) }
                }
            }
        } catch (e: Exception) {
            synchronized(this) { pending.remove(k) }
        }
        return null
    }

    private fun fetch(url: String, dest: File): Boolean {
        var c: HttpURLConnection? = null
        val part = File(dest.path + "." + Thread.currentThread().id + "." + System.nanoTime() + ".part")      // one file for each fetch: two fetches of the same tile never share one
        try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "image/png,image/jpeg,image/*")
            if (c.responseCode != 200) return false
            if (!(c.contentType ?: "").startsWith("image/")) return false
            dest.parentFile?.mkdirs()
            var total = 0
            c.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_TILE_BYTES) throw IOException("tile too large")
                        out.write(buf, 0, n)
                    }
                }
            }
            return total > 0 && part.renameTo(dest)
        } catch (e: Exception) {
            return false
        } finally {
            c?.disconnect()
            if (part.exists()) part.delete()
        }
    }

    /**
     * Fetches the tiles around the middle of the view (about 1.5 km each way, from a wide view down to the sharpest zoom) into the cache, nearest
     * first, so the map works without a network. At most [SAVE_LIMIT] tiles. [done] is called on the main thread with a text for the screen.
     */
    fun saveArea(done: (String) -> Unit) {
        val fs = stats
        val here = centerLatLon()
        if (saving || fs == null || here == null) { done(tr("No GPS position yet")); return }
        val lat = here[0]
        val lon = here[1]
        val tpl = template
        val top = MapTiles.maxZoomOf(type)
        saving = true
        try {
            saver.execute {
                val all = ArrayList<MapTiles.Tile>()
                var z = 13
                while (z <= top) {
                    val part = MapTiles.cover(lat, lon, 1500.0, z)
                    if (all.size + part.size > SAVE_LIMIT) break
                    all.addAll(part)
                    z++
                }
                var got = 0
                var ok = true
                for (t in all) {
                    val f = File(dir, MapTiles.cachePath(tpl, t))
                    if (f.exists() || fetch(MapTiles.url(tpl, t), f)) got++ else { ok = false; if (got == 0) break }
                }
                val text = if (got == 0) tr("No network") else if (ok) tr("Map area saved: {0} tiles", got) else tr("Map area partly saved: {0} tiles, some could not be fetched", got)
                saving = false
                main.post { done(text) }
            }
        } catch (e: Exception) {
            saving = false
            done(tr("No network"))
        }
    }

    @Volatile private var cancelled = false

    /** The kind of map in use (MapTiles.STREET and so on), for the size estimate of a download. */
    fun mapType(): Int = type

    /** The position at the middle of the view, or null when there is no position yet. */
    fun centerLatLon(): DoubleArray? {
        if (!hasPlace()) return null
        rebase()
        return doubleArrayOf(latOf(cy, refLat()), lonOf(cx, refLat(), refLon()))
    }

    /** Stops a running [downloadTiles] after the tile it is fetching. */
    fun cancelDownload() { cancelled = true }

    /**
     * Fetches the given tiles into the cache, one at a time, skipping the ones already there. [progress] gets (done, total) on the main thread about
     * every ten tiles; [done] gets a text for the screen. The list is the widest zoom first, so a download that stops early still gives a map.
     */
    fun downloadTiles(tiles: List<MapTiles.Tile>, progress: (Int, Int) -> Unit, done: (String) -> Unit) {
        if (saving) { done(tr("A download is already running")); return }
        val tpl = template
        val total = tiles.size
        cancelled = false
        saving = true
        try {
            saver.execute {
                var got = 0
                var seen = 0
                var misses = 0
                var stopped = false
                for (t in tiles) {
                    if (cancelled) { stopped = true; break }
                    val f = File(dir, MapTiles.cachePath(tpl, t))
                    if (f.exists() || fetch(MapTiles.url(tpl, t), f)) { got++; misses = 0 } else { misses++; if (got == 0 && misses >= 3) break }
                    seen++
                    if (seen % 10 == 0) { val n = seen; main.post { progress(n, total) } }
                }
                val text = when {
                    stopped -> tr("Download stopped: {0} of {1} tiles saved", got, total)
                    got == 0 -> tr("No network")
                    got == total -> tr("Map area saved: {0} tiles", got)
                    else -> tr("Map area partly saved: {0} tiles, some could not be fetched", got)
                }
                saving = false
                main.post { done(text) }
            }
        } catch (e: Exception) {
            saving = false
            done(tr("No network"))
        }
    }

    // ------------------------------------------------------------------ drawing

    private fun lonOf(eastM: Double, homeLat: Double, homeLon: Double): Double =
        homeLon + Math.toDegrees(eastM / (FlightPath.EARTH_M * Math.max(0.05, Math.cos(Math.toRadians(homeLat)))))

    private fun latOf(northM: Double, homeLat: Double): Double = homeLat + Math.toDegrees(northM / FlightPath.EARTH_M)

    /** Called once when drawing the map fails: the page switches itself off instead of taking the app down. */
    var onError: ((Throwable) -> Unit)? = null

    override fun onDraw(c: Canvas) {
        try {
            draw2d(c)
        } catch (e: Throwable) {
            val report = onError
            if (report != null) post { report(e) } else throw e
        }
    }

    private fun draw2d(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRect(0f, 0f, w, h, ground)
        val fs = stats
        val homed = fs != null && fs.hasHome()
        if (fs == null || !(homed || preSet || browseSet)) {
            textPaint.textSize = (if (inset) 12f else 20f) * density
            c.drawText(tr("Waiting for the GPS position"), w / 2, h / 2, textPaint)
            drawBorder(c, w, h)
            return
        }
        rebase()
        val hasAircraft = homed || preSet
        val acE = if (homed) fs.eastM() else if (preSet) preE else 0.0
        val acN = if (homed) fs.northM() else if (preSet) preN else 0.0
        if (follow && hasAircraft) { cx = acE; cy = acN }
        val homeLat = refLat()
        val homeLon = refLon()
        val s = if (inset) INSET_SCALE.coerceAtMost(scale) else scale
        val ccx = cx
        val ccy = cy

        // ---- the tiles
        val centreLat = latOf(ccy, homeLat)
        val z = Math.round(Math.log(MapTiles.CIRCUMFERENCE_M * Math.cos(Math.toRadians(centreLat)) * s / 256.0) / Math.log(2.0)).toInt()
            .coerceIn(MapTiles.MIN_ZOOM, MapTiles.maxZoomOf(type))
        val halfE = w / 2.0 / s
        val halfN = h / 2.0 / s
        val x0 = Math.floor(MapTiles.lonToX(lonOf(ccx - halfE, homeLat, homeLon), z)).toInt()
        val x1 = Math.floor(MapTiles.lonToX(lonOf(ccx + halfE, homeLat, homeLon), z)).toInt()
        val y0 = Math.floor(MapTiles.latToY(latOf(ccy + halfN, homeLat), z)).toInt()
        val y1 = Math.floor(MapTiles.latToY(latOf(ccy - halfN, homeLat), z)).toInt()
        if ((x1 - x0 + 1).toLong() * (y1 - y0 + 1) <= MAX_VISIBLE_TILES) {
            val n = 1 shl z
            for (ty in y0..y1) for (tx in x0..x1) {
                if (ty < 0 || ty >= n) continue
                val t = MapTiles.Tile(z, MapTiles.wrapX(tx, z), ty)         // past the 180th meridian the map goes on with the tiles of the other side
                val bmp = tileBitmap(t) ?: continue
                val left = px(MapTiles.eastM(homeLat, homeLon, MapTiles.xToLon(tx.toDouble(), z)), ccx, s, w)
                val right = px(MapTiles.eastM(homeLat, homeLon, MapTiles.xToLon(tx + 1.0, z)), ccx, s, w)
                val topY = py(MapTiles.northM(homeLat, MapTiles.yToLat(ty.toDouble(), z)), ccy, s, h)
                val bottomY = py(MapTiles.northM(homeLat, MapTiles.yToLat(ty + 1.0, z)), ccy, s, h)
                rect.set(left, topY, right, bottomY)
                c.drawBitmap(bmp, null, rect, tilePaint)
            }
        }

        // ---- range rings round home
        if (rings && !inset && homed) {
            var step = RING_STEPS[RING_STEPS.size - 1]
            for (r in RING_STEPS) if (r * s >= 90 * density) { step = r; break }
            val hx = px(0.0, ccx, s, w)
            val hy = py(0.0, ccy, s, h)
            c.drawCircle(hx, hy, (step * s).toFloat(), ringPaint)
            c.drawCircle(hx, hy, (step * 2 * s).toFloat(), ringPaint)
            textPaint.textSize = 12f * density
            textPaint.color = 0xFF9FD8F5.toInt()
            c.drawText(Math.round(step).toString() + " m", hx, hy - (step * s).toFloat() - 4f * density, textPaint)
            c.drawText(Math.round(step * 2).toString() + " m", hx, hy - (step * 2 * s).toFloat() - 4f * density, textPaint)
            textPaint.color = Color.WHITE
        }

        // ---- the track and the line home to aircraft
        val n = if (homed) fs.trailSize() else 0
        if (n >= 2) {
            path.reset()
            for (i in 0 until n) {
                val x = px(fs.trailEast(i), ccx, s, w)
                val y = py(fs.trailNorth(i), ccy, s, h)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            c.drawPath(path, trailPaint)
        }
        val ax = px(acE, ccx, s, w)
        val ay = py(acN, ccy, s, h)
        val hx = px(0.0, ccx, s, w)
        val hy = py(0.0, ccy, s, h)
        if (!inset && homed) c.drawLine(hx, hy, ax, ay, linePaint)

        // ---- home and the aircraft
        val unit = (if (inset) 0.6f else 1f) * density
        if (homed) {
            homePaint.color = 0xFF2E7D32.toInt()
            c.drawCircle(hx, hy, 12f * unit, homePaint)
            homePaint.color = Color.WHITE
            c.drawCircle(hx, hy, 12f * unit, ringStroke(3f * unit))
        }
        val hdg = (if (homed) fs.headingDeg() else preHeading).let { if (it.isNaN()) 0.0 else it }
        if (!hasAircraft) {
            textPaint.textSize = (if (inset) 11f else 14f) * density
            val msg = tr("No GPS position: showing a saved area")
            val tw = textPaint.measureText(msg) + 16f * density
            c.drawRect(w / 2 - tw / 2, 0f, w / 2 + tw / 2, 24f * density, shade)
            c.drawText(msg, w / 2, 17f * density, textPaint)
            drawCredit(c, w, h)
            drawBorder(c, w, h)
            return
        }
        c.save()
        c.translate(ax, ay)
        c.rotate(hdg.toFloat())
        path.reset()
        path.moveTo(0f, -18f * unit)
        path.lineTo(13f * unit, 15f * unit)
        path.lineTo(0f, 8f * unit)
        path.lineTo(-13f * unit, 15f * unit)
        path.close()
        planePaint.color = 0xFFFF4D4D.toInt()
        c.drawPath(path, planePaint)
        c.drawPath(path, ringStroke(2f * unit))
        c.restore()

        drawCredit(c, w, h)
        drawBorder(c, w, h)
    }

    /** The credit line, as the map's licence asks. */
    private fun drawCredit(c: Canvas, w: Float, h: Float) {
        if (inset) return
        textPaint.textSize = 11f * density
        val tw = textPaint.measureText(credit) + 16f * density
        c.drawRect(w / 2 - tw / 2, h - 20f * density, w / 2 + tw / 2, h, shade)
        c.drawText(credit, w / 2, h - 6f * density, textPaint)
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE; it.color = Color.WHITE }

    private fun ringStroke(width: Float): Paint { strokePaint.strokeWidth = width; return strokePaint }

    private fun drawBorder(c: Canvas, w: Float, h: Float) {
        if (!inset) return
        val b = 3f * density
        c.drawRect(b / 2, b / 2, w - b / 2, h - b / 2, ringStroke(b))
    }

    private fun px(east: Double, centre: Double, s: Double, w: Float): Float = (w / 2.0 + (east - centre) * s).toFloat()
    private fun py(north: Double, centre: Double, s: Double, h: Float): Float = (h / 2.0 - (north - centre) * s).toFloat()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!inset) pinch.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private companion object {
        const val MIN_SCALE = 0.02
        const val MAX_SCALE = 6.0
        const val INSET_SCALE = 0.25
        const val MAX_VISIBLE_TILES = 80
        const val SAVE_LIMIT = 1200
        const val MAX_TILE_BYTES = 600 * 1024
        val RING_STEPS = doubleArrayOf(50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0)
    }
}
