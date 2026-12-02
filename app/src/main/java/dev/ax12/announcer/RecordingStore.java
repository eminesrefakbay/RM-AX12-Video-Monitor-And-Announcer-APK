// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The folder of recorded videos (next to the flight logs). A video is named AX-HUD-VID_ followed by the wall-clock time, in milliseconds,
 * of its first picture; a flight log stores the wall-clock time of its start ("started_ms"), so the two can be matched and played in sync.
 * Plain Java.
 */
public final class RecordingStore {
    private RecordingStore() {}

    public static final String PREFIX = "AX-HUD-VID_";
    public static final String SUFFIX = ".mp4";
    /** How many recordings are kept; the oldest are deleted when a recording ends. */
    public static final int KEEP = 8;

    /** The length of a video in milliseconds, or a negative number when it cannot be read. */
    public interface Duration { long ms(File f); }

    /** A video that belongs to a flight, and where its first picture lies on the wall clock. */
    public static final class Match {
        public final File file;
        public final long startMs;
        public final long durationMs;
        Match(File file, long startMs, long durationMs) { this.file = file; this.startMs = startMs; this.durationMs = durationMs; }
    }

    public static String nameFor(long wallMs) { return PREFIX + wallMs + SUFFIX; }

    /** The wall-clock start in the name of a video, or -1 when the file is not one of ours. */
    public static long startOf(File f) {
        String n = f.getName();
        if (!n.startsWith(PREFIX) || !n.endsWith(SUFFIX)) return -1;
        try {
            long v = Long.parseLong(n.substring(PREFIX.length(), n.length() - SUFFIX.length()));
            return v > 0 ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The videos, the newest first. */
    public static List<File> files(File dir) {
        List<File> out = new ArrayList<File>();
        File[] all = dir.listFiles();
        if (all == null) return out;
        for (File f : all) if (f.isFile() && startOf(f) > 0) out.add(f);
        Collections.sort(out, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(startOf(b), startOf(a)); }
        });
        return out;
    }

    /** Keeps the newest {@code keep} videos and deletes the rest. Returns how many were deleted. */
    public static int prune(File dir, int keep) {
        List<File> all = files(dir);
        int deleted = 0;
        for (int i = Math.max(0, keep); i < all.size(); i++) if (all.get(i).delete()) deleted++;
        return deleted;
    }

    public static long totalBytes(File dir) {
        long n = 0;
        for (File f : files(dir)) n += f.length();
        return n;
    }

    /**
     * The video that covers the most of a flight, or null. A video belongs to a flight when the two overlap in time; a video that was
     * started by hand before arming, or that ran on after disarming, still counts. Only videos that start before the flight ends and
     * not more than three hours before it begins are opened to read their length.
     */
    public static Match find(File dir, long logStartMs, long logDurationMs, Duration duration) {
        if (logStartMs <= 0 || logDurationMs <= 0) return null;
        long logEnd = logStartMs + logDurationMs;
        Match best = null;
        long bestOverlap = 0;
        for (File f : files(dir)) {
            long vs = startOf(f);
            if (vs > logEnd) continue;
            if (vs < logStartMs - 3L * 3600_000L) break;                 // newest first: everything after this is older still
            long vd = duration.ms(f);
            if (vd <= 0) continue;
            long overlap = Math.min(logEnd, vs + vd) - Math.max(logStartMs, vs);
            if (overlap > bestOverlap) { bestOverlap = overlap; best = new Match(f, vs, vd); }
        }
        return best;
    }

    /** Where to look in a video for a position of the replay: replay position plus this (negative before the video starts). */
    public static long offsetMs(long logStartMs, long videoStartMs) { return logStartMs - videoStartMs; }
}
