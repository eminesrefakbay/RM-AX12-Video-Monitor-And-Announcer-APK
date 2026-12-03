// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;

/** Tests of the preflight map download: the typed centre, radius and zoom, the tile plan and the pieces on the screens. */
public class MapDownloadTests {
    static int failures = 0, checks = 0;
    static void check(boolean ok, String what) { checks++; if (!ok) { failures++; System.out.println("FAIL: " + what); } }
    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-9; }
    static String read(String p) throws Exception { return new String(Files.readAllBytes(Paths.get(p)), StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception {
        // ---------- coordinates
        String[] same = {"36.8121, 34.6415", "36.8121 34.6415", "36,8121 34,6415", "36.8121;34.6415", "36.8121 N 34.6415 E", "36.8121°N, 34.6415°E", "  36.8121,34.6415 ", "36,8121; 34,6415"};
        for (String t : same) {
            double[] c = MapDownload.parseCoordinates(t);
            check(c != null && near(c[0], 36.8121) && near(c[1], 34.6415), "position: " + t);
        }
        double[] sw = MapDownload.parseCoordinates("33.9 S 18.4 W");
        check(sw != null && near(sw[0], -33.9) && near(sw[1], -18.4), "S and W make negative numbers");
        double[] neg = MapDownload.parseCoordinates("-33.9, -70.6");
        check(neg != null && near(neg[0], -33.9) && near(neg[1], -70.6), "signed numbers");
        check(MapDownload.parseCoordinates("") == null && MapDownload.parseCoordinates(null) == null && MapDownload.parseCoordinates("abc") == null, "empty and nonsense");
        check(MapDownload.parseCoordinates("36.8") == null && MapDownload.parseCoordinates("1 2 3") == null, "one number or three numbers is not a position");
        check(MapDownload.parseCoordinates("91, 20") == null && MapDownload.parseCoordinates("86, 20") == null && MapDownload.parseCoordinates("36, 181") == null, "outside the map");
        check(MapDownload.parseCoordinates("36.8 E 34.6 N") == null, "letters on the wrong numbers");
        check(near(MapDownload.parseCoordinates("0, 0")[0], 0), "zero zero");

        // ---------- radius and zoom
        check(near(MapDownload.parseRadiusKm("2"), 2000) && near(MapDownload.parseRadiusKm("2,5"), 2500) && near(MapDownload.parseRadiusKm("0.8 km"), 800), "radius in km");
        check(Double.isNaN(MapDownload.parseRadiusKm("0.1")) && Double.isNaN(MapDownload.parseRadiusKm("11")) && Double.isNaN(MapDownload.parseRadiusKm("x")) && Double.isNaN(MapDownload.parseRadiusKm("")) && Double.isNaN(MapDownload.parseRadiusKm("-2")), "radius limits");
        check(near(MapDownload.parseRadiusKm("0.2"), 200) && near(MapDownload.parseRadiusKm("10"), 10000), "radius edges are allowed");
        check(MapDownload.parseMaxZoom("15", 19) == 15 && MapDownload.parseMaxZoom("", 19) == 16 && MapDownload.parseMaxZoom("x", 19) == 16, "zoom typed, default 16");
        check(MapDownload.parseMaxZoom("30", 17) == 17 && MapDownload.parseMaxZoom("3", 17) == 12 && MapDownload.parseMaxZoom("16", 14) == 14, "zoom kept in range");

        // ---------- plan
        MapDownload.Plan p = MapDownload.plan(36.8121, 34.6415, 2000, 16, MapTiles.STREET);
        check(!p.tooBig && p.total == p.tiles.size() && p.total > 0 && p.minZoom == 12 && p.maxZoom == 16, "a 2 km area is a plan with tiles");
        check(p.tiles.get(0).z == 12 && p.tiles.get(p.tiles.size() - 1).z == 16, "the widest zoom comes first");
        Set<String> seen = new HashSet<String>();
        boolean dup = false;
        for (MapTiles.Tile t : p.tiles) if (!seen.add(t.z + "/" + t.x + "/" + t.y)) dup = true;
        check(!dup, "no tile twice");
        check(p.estimatedBytes == p.total * MapDownload.bytesPerTile(MapTiles.STREET), "size estimate from the count");
        MapDownload.Plan big = MapDownload.plan(36.8121, 34.6415, 10000, 17, MapTiles.STREET);
        check(big.tooBig && big.tiles.isEmpty() && big.total > MapDownload.MAX_TILES, "10 km at zoom 17 is too many tiles");
        MapDownload.Plan small = MapDownload.plan(36.8121, 34.6415, 200, 14, MapTiles.STREET);
        check(!small.tooBig && small.total >= 3 && small.total < 40, "a 200 m area at zoom 14 is a few tiles");
        MapDownload.Plan more = MapDownload.plan(36.8121, 34.6415, 2000, 14, MapTiles.STREET);
        check(more.total < p.total, "less detail, fewer tiles");
        check(MapDownload.plan(36.8121, 34.6415, 2000, 16, MapTiles.SATELLITE).estimatedBytes > p.estimatedBytes, "satellite tiles are larger");
        MapDownload.Plan pole = MapDownload.plan(84.0, 10.0, 2000, 14, MapTiles.STREET);
        check(pole.total > 0, "a plan near the pole works");
        MapDownload.Plan edge = MapDownload.plan(0.0, 179.99, 2000, 14, MapTiles.STREET);
        check(edge.total > 0 && !edge.tooBig, "a plan at the date line works");
        check(MapDownload.sizeText(100) .equals("< 1 MB") && MapDownload.sizeText(5L * 1024 * 1024).equals("5.0 MB") && MapDownload.sizeText(42L * 1024 * 1024).equals("42 MB"), "size texts");
        check(MapDownload.coordinatesText(36.8121, 34.6415).equals("36.812100, 34.641500"), "position text");
        double[] back = MapDownload.parseCoordinates(MapDownload.coordinatesText(-12.345678, 45.678901));
        check(back != null && near(back[0], -12.345678) && near(back[1], 45.678901), "the text reads back");

        // ---------- the 180th meridian
        check(Math.abs(MapTiles.lonDelta(-179.99 - 179.99) - 0.02) < 1e-9 && Math.abs(MapTiles.lonDelta(179.99 + 179.99) + 0.02) < 1e-9 && MapTiles.lonDelta(10) == 10 && MapTiles.lonDelta(-180) == -180, "a longitude difference across 180 degrees is small");
        check(Math.abs(MapTiles.eastM(0, 179.999, -179.999) - 222.4) < 1.0 && MapTiles.eastM(0, 179.999, -179.999) > 0, "east of a point just before the meridian is a few hundred metres, not 40000 km");
        java.util.List<MapTiles.Tile> across = MapTiles.cover(0.0, 179.999, 2000, 14);
        boolean low = false, high = false, bad = false;
        for (MapTiles.Tile t : across) { if (t.x == 0) low = true; if (t.x == (1 << 14) - 1) high = true; if (t.x < 0 || t.x >= (1 << 14)) bad = true; }
        check(low && high && !bad, "tiles at the 180th meridian come from both sides of the map");
        MapDownload.Plan seam = MapDownload.plan(0.0, -179.999, 2000, 15, MapTiles.STREET);
        int seamCount = 0;
        for (int z = 12; z <= 15; z++) seamCount += MapTiles.cover(0.0, -179.999, 2000, z).size();
        check(seam.total == seamCount && seam.tiles.size() == seamCount, "the count of a plan at the seam equals the tiles it lists");
        Set<String> seamSeen = new HashSet<String>();
        boolean seamDup = false;
        for (MapTiles.Tile t : seam.tiles) if (!seamSeen.add(t.z + "/" + t.x + "/" + t.y)) seamDup = true;
        check(!seamDup, "no tile twice at the seam");
        check(MapTiles.wrapX(-1, 3) == 7 && MapTiles.wrapX(8, 3) == 0 && MapTiles.wrapX(3, 3) == 3, "tile columns wrap");
        int[] wide = MapTiles.columns(-400, 400, 2);
        check(wide[1] - wide[0] + 1 == 4, "a range wider than the world is one turn of it");
        String dir2 = "app/src/main/java/dev/ax12/announcer/";
        check(read(dir2 + "LiveMapView.kt").contains("MapTiles.wrapX(tx, z)") && read(dir2 + "FlightStats.java").contains("MapTiles.lonDelta") && read(dir2 + "FlightPath.java").contains("MapTiles.lonDelta"), "the map and the flight path wrap at the 180th meridian");
        check(read(dir2 + "LiveMapView.kt").contains("Thread.currentThread().id") && read(dir2 + "MapLayer.kt").contains("Thread.currentThread().id") && !read(dir2 + "MapLayer.kt").contains("File(dest.path + \".part\")"), "every tile fetch has its own temporary file");
        String bridge = read("app/src/main/cpp/bridge_core.cpp");
        check(bridge.contains("bool startWorker(State& s)") && bridge.contains("catch (...)") && bridge.indexOf("std::thread(workerLoop)") == bridge.lastIndexOf("std::thread(workerLoop)"), "a worker thread that cannot be made gives result 2 instead of ending the app");

        // ---------- the pieces are in place
        String dir = "app/src/main/java/dev/ax12/announcer/";
        String page = read(dir + "MapPage.kt"), view = read(dir + "LiveMapView.kt"), panel = read(dir + "SettingsPanel.kt"), main = read(dir + "MainActivity.kt");
        check(page.contains("MapDownload.parseCoordinates") && page.contains("MapDownload.plan(") && page.contains("fun openDownload()") && page.contains("map.downloadTiles"), "the dialog uses the tested logic");
        check(view.contains("fun downloadTiles(") && view.contains("fun cancelDownload()") && view.contains("fun centerLatLon()"), "the map view fetches and can stop");
        check(panel.contains("host.openMapDownload()") && main.contains("override fun openMapDownload()"), "Settings opens the download");
        check(view.contains("fun goTo(") && view.contains("browseSet") && view.contains("private fun rebase()") && page.contains("map.goTo(") && page.contains("\"mapArea\""), "the map can show a saved area without a GPS position");
        check(read(dir + "SettingsFile.java").contains("s(\"mapArea\")") && read(dir + "SettingsFile.java").contains("d(\"mapArea\""), "the settings file knows mapArea");
        int callAt = bridge.indexOf("if (!startWorker(s)) return 2;");
        check(callAt > 0 && bridge.lastIndexOf("std::lock_guard<std::mutex> lock(s.m);\n        if (!startWorker", callAt) < 0, "startWorker is never called while the state lock is held (it takes the lock itself)");
        System.out.println("MapDownloadTests: " + checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
    }
}
