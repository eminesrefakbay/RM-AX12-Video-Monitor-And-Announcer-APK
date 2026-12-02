// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Downloading a map area before the flight: a centre point (typed, as "36.8121, 34.6415"), a radius and the sharpest zoom make the list of
 * tiles to fetch, with a count and a size estimate to show before anything is downloaded. The tiles go into the cache the replay map and the
 * live map both read, so the area is there at the field without a network. Plain Java, tested on a PC.
 */
public final class MapDownload {
    private MapDownload() {}

    public static final double MIN_RADIUS_M = 200.0, MAX_RADIUS_M = 10000.0;
    /** The widest view first: from this zoom a tile is about 10 km wide, so even a small area has a picture. */
    public static final int MIN_ZOOM = 12;
    public static final int DEFAULT_MAX_ZOOM = 16;
    /**
     * At most this many tiles in one download. The public tile servers ask for no bulk downloading, and the cache keeps about 80 MB: a
     * download that fills the cache would push out the maps of flights the person looks at. 3000 tiles is about 60 to 90 MB at the most.
     */
    public static final int MAX_TILES = 3000;

    // ------------------------------------------------------------------ what the person types

    /**
     * A position typed or pasted: "36.8121, 34.6415", "36.8121 34.6415", "36,8121 34,6415", "36.8121;34.6415", "36.8121 N 34.6415 E". Latitude first.
     * @return {latitude, longitude}, or null when it is not a position the map can show (latitude within 85 degrees)
     */
    public static double[] parseCoordinates(String text) {
        if (text == null) return null;
        String s = text.replace('°', ' ').replace('′', ' ').replace('″', ' ').trim();
        if (s.isEmpty()) return null;
        String[] parts;
        if (s.indexOf(';') >= 0) parts = s.split(";");
        else if (count(s, ',') == 1 && (s.matches(".*,\\s.*") || s.indexOf(' ') < 0)) parts = s.split(",");      // "a, b" or "a,b"; a comma inside a number ("36,8 34,6") is a decimal comma
        else parts = s.trim().split("\\s+");
        if (parts.length == 3 && (parts[1].equalsIgnoreCase("N") || parts[1].equalsIgnoreCase("S"))) return null;
        // "36.8121 N 34.6415 E" splits into four parts: put each letter back with its number
        if (parts.length == 4) parts = new String[]{parts[0] + parts[1], parts[2] + parts[3]};
        if (parts.length != 2) return null;
        double lat = number(parts[0], "NS"), lon = number(parts[1], "EW");
        if (Double.isNaN(lat) || Double.isNaN(lon)) return null;
        if (Math.abs(lat) > 85.0 || Math.abs(lon) > 180.0) return null;
        return new double[]{lat, lon};
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    /** A number with an optional letter after it (N, S, E or W); S and W make it negative. NaN when it is not a number. */
    private static double number(String raw, String letters) {
        String t = raw.trim().replace(',', '.');
        if (t.isEmpty()) return Double.NaN;
        double sign = 1;
        char last = Character.toUpperCase(t.charAt(t.length() - 1));
        if (Character.isLetter(last)) {
            if (letters.indexOf(last) < 0) return Double.NaN;
            if (last == 'S' || last == 'W') sign = -1;
            t = t.substring(0, t.length() - 1).trim();
        }
        if (!t.matches("[+-]?[0-9]+(\\.[0-9]+)?|[+-]?\\.[0-9]+")) return Double.NaN;
        try { return sign * Double.parseDouble(t); } catch (NumberFormatException e) { return Double.NaN; }
    }

    /** A radius typed in kilometres ("2", "2.5", "0,8"). @return metres, or NaN when it is not a number or outside 0.2 to 10 km */
    public static double parseRadiusKm(String text) {
        if (text == null) return Double.NaN;
        String t = text.trim().replace(',', '.').replaceAll("(?i)\\s*km$", "");
        if (!t.matches("[0-9]+(\\.[0-9]+)?|\\.[0-9]+")) return Double.NaN;
        double m = Double.parseDouble(t) * 1000.0;
        return m < MIN_RADIUS_M || m > MAX_RADIUS_M ? Double.NaN : m;
    }

    /** The sharpest zoom typed: a whole number, kept between the widest zoom and what the kind of map has (see MapTiles.maxZoomOf). */
    public static int parseMaxZoom(String text, int typeMax) {
        int top = Math.max(MIN_ZOOM, typeMax);
        if (text == null) return Math.min(DEFAULT_MAX_ZOOM, top);
        String d = text.trim();
        if (!d.matches("[0-9]{1,2}")) return Math.min(DEFAULT_MAX_ZOOM, top);
        return Math.max(MIN_ZOOM, Math.min(top, Integer.parseInt(d)));
    }

    // ------------------------------------------------------------------ the plan

    public static final class Plan {
        /** Every tile, the widest zoom first and the tiles nearest to the centre first within a zoom (a download that stops early still has a picture). */
        public final List<MapTiles.Tile> tiles;
        public final int total;
        public final int minZoom, maxZoom;
        public final boolean tooBig;
        public final long estimatedBytes;
        Plan(List<MapTiles.Tile> tiles, int total, int minZoom, int maxZoom, boolean tooBig, long bytes) {
            this.tiles = tiles; this.total = total; this.minZoom = minZoom; this.maxZoom = maxZoom; this.tooBig = tooBig; this.estimatedBytes = bytes;
        }
    }

    /** About how big a tile is: a street tile is about 15 KB, a terrain tile 25 KB and a satellite tile 35 KB. */
    public static long bytesPerTile(int mapType) {
        if (mapType == MapTiles.SATELLITE) return 35L * 1024;
        if (mapType == MapTiles.TERRAIN) return 25L * 1024;
        return 15L * 1024;
    }

    /** How many tiles cover a circle's bounding square at one zoom: the same numbers as MapTiles.cover, without making the list. */
    static int countAt(double lat, double lon, double radiusM, int z) {
        double dLat = Math.toDegrees(radiusM / MapTiles.EARTH_M);
        double dLon = Math.toDegrees(radiusM / (MapTiles.EARTH_M * Math.max(0.05, Math.cos(Math.toRadians(lat)))));
        int n = 1 << z;
        int x0 = clamp((int) Math.floor(MapTiles.lonToX(lon - dLon, z)), n), x1 = clamp((int) Math.floor(MapTiles.lonToX(lon + dLon, z)), n);
        int y0 = clamp((int) Math.floor(MapTiles.latToY(lat + dLat, z)), n), y1 = clamp((int) Math.floor(MapTiles.latToY(lat - dLat, z)), n);
        return (x1 - x0 + 1) * (y1 - y0 + 1);
    }

    private static int clamp(int v, int n) { return Math.max(0, Math.min(n - 1, v)); }

    /**
     * The tiles for an area. When there would be more than {@link #MAX_TILES} the plan says so (tooBig) and holds no tiles, so the screen
     * can ask for a smaller radius or a lower zoom.
     */
    public static Plan plan(double lat, double lon, double radiusM, int maxZoom, int mapType) {
        int top = Math.max(MIN_ZOOM, Math.min(MapTiles.maxZoomOf(mapType), maxZoom));
        int total = 0;
        for (int z = MIN_ZOOM; z <= top; z++) total += countAt(lat, lon, radiusM, z);
        long bytes = total * bytesPerTile(mapType);
        if (total > MAX_TILES) return new Plan(new ArrayList<MapTiles.Tile>(), total, MIN_ZOOM, top, true, bytes);
        List<MapTiles.Tile> all = new ArrayList<MapTiles.Tile>(total);
        for (int z = MIN_ZOOM; z <= top; z++) all.addAll(MapTiles.cover(lat, lon, radiusM, z));
        return new Plan(all, total, MIN_ZOOM, top, false, bytes);
    }

    // ------------------------------------------------------------------ texts

    /** "2 MB", "17 MB", "1.4 GB" is never needed (the cap is about 100 MB). */
    public static String sizeText(long bytes) {
        double mb = bytes / (1024.0 * 1024.0);
        if (mb < 1.0) return "< 1 MB";
        return mb < 10 ? String.format(Locale.US, "%.1f MB", mb) : String.format(Locale.US, "%d MB", Math.round(mb));
    }

    /** The position the way it is typed into the box: six decimals are about 10 centimetres. */
    public static String coordinatesText(double lat, double lon) {
        return String.format(Locale.US, "%.6f, %.6f", lat, lon);
    }
}
