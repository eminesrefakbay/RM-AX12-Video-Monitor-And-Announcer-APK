// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.io.File;
import java.nio.file.Files;

/** Tests of the map + video page: how its pieces are wired (the Android code cannot run on the PC, so the source is checked), and the tile maths it relies on. */
public class MapPageTests {
    static int failures = 0, checks = 0;
    static void check(boolean ok, String what) { checks++; if (!ok) { failures++; System.out.println("FAIL: " + what); } }
    static String read(String path) throws Exception { return new String(Files.readAllBytes(new File(path).toPath()), "UTF-8"); }

    public static void main(String[] args) throws Exception {
        String kt = "app/src/main/java/dev/ax12/announcer/";
        String main = read(kt + "MainActivity.kt");
        String menu = read(kt + "MainMenu.kt");
        String page = read(kt + "MapPage.kt");
        String view = read(kt + "LiveMapView.kt");

        // ---- three pages: video, dashboard, map + video
        check(main.contains("private fun setMapPage(on: Boolean)") && main.contains("if (on && dashboardOn) setDashboard(false)") && main.contains("if (on && mapPageOn) setMapPage(false)"), "the dashboard and the map page never show together");
        check(main.contains("Prefs.setBool(this, \"mapPage\", on)") && main.contains("mapPageOn = !dashboardOn && mapPage != null && Prefs.bool(this, \"mapPage\", false)"), "the page is remembered across starts, and the dashboard wins if both were saved");
        check(menu.contains("mapTile") && menu.contains("tr(\"Map + video\")") && menu.contains("listOf(dashboardTile, mapTile, logsTile, settingsTile, exitTile)"), "the menu has a Map + video tile next to the Dashboard tile");
        check(menu.contains("if (mapPageOn()) \"video\" else \"map\"") && main.contains("{ mapPageOn },") && main.contains("{ toggleMapPage() },"), "the tile goes to the map page and back to the video");
        check(main.contains("if (mapPageOn) mapPage?.suspend(true)") && main.contains("if (mapPageOn) mapPage?.suspend(false)"), "a replay covers the page and the page comes back after it");
        check(main.contains("!(mapPageOn && mapPage?.mapFocus == true)") && main.contains("videoEditAllowed(): Boolean = !(dashboardOn || mapPageOn"), "the grey no-video screen does not hide a full-screen map, and layout editing is for the video page only");
        check(!main.contains("camera.stop()\n            camera.stop()") && main.indexOf("private fun setMapPage") > 0 && !page.contains("camera."), "the camera keeps running on the map page: swapping only resizes the video view");

        // ---- a failure of the map page never takes the app down
        check(main.contains("private fun mapPageFailed(e: Throwable)") && main.contains("Prefs.setBool(this, \"mapPage\", false)") && main.contains("} catch (e: Throwable) {\n            mapPage = null"), "if the page cannot be built or fails, it is switched off and the app carries on");
        check(main.contains("Prefs.bool(this, \"mapPageGuard\", false)") && main.contains("now - mapPageSince > 3000"), "a crash while the page was starting keeps it off at the next start, so the app can never be stuck on it");
        check(view.contains("var onError: ((Throwable) -> Unit)?") && view.contains("draw2d(c)") && page.contains("guarded { layout() }"), "drawing and layout errors are reported to the page");

        // ---- one tap swaps
        check(page.contains("smallTouch(e) { swap(false) }") && page.contains("smallTouch(e) { swap(true) }"), "a tap on the small video window shows the video, a tap on the small map shows the map");
        check(page.contains("map.inset = true") && page.contains("restoreVideo()") && page.contains("fun placeSmall()") && page.contains("fun resizeByGrip") && page.contains("ScaleGestureDetector"), "the small window can be dragged, resized by its corner or by two fingers, and the video goes back to full screen");
        check(page.contains("\"mapWinX\"") && page.contains("\"mapWinY\"") && page.contains("\"mapWinW\"") && main.contains("fun mapClean()") && main.contains("extras.setQuiet(clean)") && main.contains("|| mapClean()"), "the place and size are remembered; the map page shows none of the cards, sticks, warning bar or approval chip");
        check(page.contains("BUTTONS_WIDTH_DP = 480") && page.contains("LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)") && page.contains("it.topMargin = dp(64)"), "the buttons of a row share the width equally so that no label is squeezed, and the zoom buttons sit below the MENU button");
        check(view.contains("fun feed(v: Map<String, Double>)") && view.contains("val homed = fs != null && fs.hasHome()") && page.contains("map.feed(numbers)") && main.contains("mapPage?.update(flightStats, latestNumbers)") && view.contains("rings && !inset && homed"), "the map starts with the first GPS fix before arming (the aircraft only); home, rings and track begin with the flight");
        check(page.contains("BUTTONS_SECONDS = 5") && page.contains("poke()") && page.contains("const val SMALL_BUTTON_DP = 40") && page.contains("t.maxLines = 1"), "the buttons are smaller, stay on one line and fade away after five seconds without a touch");
        check(page.contains("Prefs.setBool(activity, \"mapFocus\", toMap)"), "which one is large is remembered");
        check(page.contains("tr(\"Save this area for offline\")") && page.contains("tr(\"Follow aircraft\")") && page.contains("tr(\"Show home\")") && page.contains("tr(\"Range rings\")"), "the full map has the save, follow, home and rings buttons");

        // ---- the map view
        check(view.contains("MapTiles.cachePath(tpl, t)") && view.contains("maptiles"), "the live map reads and fills the same tile cache as the replay map");
        check(view.contains("MapTiles.creditFor(") && view.contains("c.drawText(credit"), "the credit line of the map is drawn");
        check(view.contains("fs.trailEast(i)") && view.contains("fs.headingDeg()") && view.contains("fs.homeLat()") && view.contains("hasHome()"), "it draws the home point, the track and the aircraft from the flight statistics, and waits for a GPS position");
        check(view.contains("SAVE_LIMIT") && view.contains("MapTiles.cover(") && view.contains("MAX_TILE_BYTES"), "saving an area is bounded in tiles and in tile size");
        check(view.contains("if (inset) return false"), "the small map takes a tap only, no dragging");

        // ---- the tile maths the view uses: a tile's size on screen at the chosen zoom is between half and one and a half of 256 px
        for (double lat : new double[]{0, 37, 60}) {
            for (double scale : new double[]{0.05, 0.4, 2.0}) {
                int z = (int) Math.round(Math.log(MapTiles.tileMeters(lat, 0) * scale / 256.0) / Math.log(2.0));
                double px = MapTiles.tileMeters(lat, z) * scale;
                check(px >= 256 * 0.70 && px <= 256 * 1.42, "zoom " + z + " at " + lat + " deg and " + scale + " px/m gives a tile of " + (int) px + " px");
            }
        }
        // a longitude and a latitude round-trip through the view's metres-to-degrees step
        double homeLat = 37.0, homeLon = 35.3, e = 1234.0, n = -567.0;
        double lon = homeLon + Math.toDegrees(e / (FlightPath.EARTH_M * Math.cos(Math.toRadians(homeLat))));
        double lat = homeLat + Math.toDegrees(n / FlightPath.EARTH_M);
        check(Math.abs(MapTiles.eastM(homeLat, homeLon, lon) - e) < 0.01 && Math.abs(MapTiles.northM(homeLat, lat) - n) < 0.01, "metres to degrees and back is exact");

        System.out.println(checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
    }
}
