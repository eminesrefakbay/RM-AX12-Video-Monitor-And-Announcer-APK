// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.io.File;
import java.io.FileWriter;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/** Tests of the video recording's file handling: names, finding the video of a flight, the offset, clean-up, and the log's wall-clock start. */
public class RecordingTests {
    static int failures = 0, checks = 0;
    static void check(boolean ok, String what) { checks++; if (!ok) { failures++; System.out.println("FAIL: " + what); } }

    static File make(File d, long start) throws Exception {
        File f = new File(d, RecordingStore.nameFor(start));
        FileWriter w = new FileWriter(f); w.write("x"); w.close();
        return f;
    }

    static String read(String path) throws Exception { return new String(Files.readAllBytes(new File(path).toPath()), "UTF-8"); }

    public static void main(String[] args) throws Exception {
        File d = Files.createTempDirectory("axrec").toFile();

        check(RecordingStore.nameFor(1700000000123L).equals("AX-HUD-VID_1700000000123.mp4"), "a video is named after the wall-clock time of its first picture");
        check(RecordingStore.startOf(new File("AX-HUD-VID_1700000000123.mp4")) == 1700000000123L, "and the time is read back from the name");
        check(RecordingStore.startOf(new File("AX-HUD_2026-11-07_14-55-33.csv")) == -1 && RecordingStore.startOf(new File("AX-HUD-VID_abc.mp4")) == -1 && RecordingStore.startOf(new File("AX-HUD-VID_5.txt")) == -1, "other files are not videos");
        check(!LogStore.isLog(new File(d, "AX-HUD-VID_1700000000123.mp4")), "a video is never taken for a flight log");

        // ---------- finding the video of a flight ----------
        long logStart = 1_800_000_000_000L;
        File early = make(d, logStart - 20_000);            // started by hand 20 s before arming, 60 s long: covers the first 40 s of a 5 min flight
        File other = make(d, logStart - 5 * 3600_000L);     // five hours earlier: another day's video
        File later = make(d, logStart + 10 * 60_000L);      // after the flight
        RecordingStore.Duration lengths = new RecordingStore.Duration() {
            public long ms(File f) { return f.equals(early) ? 60_000 : f.equals(other) ? 600_000 : f.equals(later) ? 60_000 : -1; }
        };
        RecordingStore.Match m = RecordingStore.find(d, logStart, 5 * 60_000L, lengths);
        check(m != null && m.file.equals(early) && m.startMs == logStart - 20_000, "the video that overlaps the flight is found, also when it began before arming");
        check(RecordingStore.offsetMs(logStart, m.startMs) == 20_000, "the replay's position plus 20 s is where to look in it");
        File best = make(d, logStart + 1_000);              // covers nearly all of the flight
        RecordingStore.Duration lengths2 = new RecordingStore.Duration() {
            public long ms(File f) { return f.equals(best) ? 290_000 : lengths.ms(f); }
        };
        m = RecordingStore.find(d, logStart, 5 * 60_000L, lengths2);
        check(m != null && m.file.equals(best) && RecordingStore.offsetMs(logStart, m.startMs) == -1_000, "of two videos, the one that covers more of the flight wins; a video that starts later has a negative offset");
        check(RecordingStore.find(d, logStart + 2 * 3600_000L, 60_000L, lengths2) == null, "a flight with no video at its time has none");
        check(RecordingStore.find(d, 0, 60_000L, lengths2) == null && RecordingStore.find(d, logStart, 0, lengths2) == null, "a log without a wall-clock start or without rows has none");
        check(RecordingStore.find(d, logStart, 5 * 60_000L, new RecordingStore.Duration() { public long ms(File f) { return -1; } }) == null, "a video that cannot be read is skipped");

        // ---------- order and clean-up ----------
        check(RecordingStore.files(d).get(0).equals(later), "the newest video is first");
        File logFile = new File(d, "AX-HUD_2026-11-07_14-55-33.csv");
        FileWriter w = new FileWriter(logFile); w.write("# AX-HUD flight log\n"); w.close();
        check(RecordingStore.prune(d, 2) == 2 && RecordingStore.files(d).size() == 2 && logFile.exists(), "pruning keeps the newest videos and never touches a flight log");
        check(RecordingStore.totalBytes(d) == 2, "the size of the recordings");
        check(LogStore.files(d).size() == 1 && LogStore.prune(d, 0) == 1 && RecordingStore.files(d).size() == 2, "and a log clean-up never touches a video");

        // ---------- the log stores its wall-clock start ----------
        File ld = Files.createTempDirectory("axlogrec").toFile();
        final long wall = 1_800_000_123_456L;
        FlightLogger lg = new FlightLogger(ld, new FlightLogger.Wall() { public long now() { return wall; } }, new FlightLogger.MetaSource() {
            public Map<String, String> get() { return new LinkedHashMap<String, String>(); }
        });
        lg.configure(true, 3, java.util.Arrays.asList("ch1"), 1);
        Map<String, Double> nums = new java.util.HashMap<String, Double>();
        nums.put("ch1", 1500.0);
        lg.update(1000, true, nums, new java.util.HashMap<String, String>());
        lg.close();
        FlightLog log = LogFormat.readFile(LogStore.files(ld).get(0), 1_000_000);
        check(log.metaNumber("started_ms", -1) == (double) wall, "the log header holds the wall-clock start in milliseconds: " + log.meta("started_ms", ""));

        // ---------- the screen and the camera use it ----------
        String kt = "app/src/main/java/dev/ax12/announcer/";
        String main = read(kt + "MainActivity.kt");
        String cam = read(kt + "CameraPreview.kt");
        String rec = read(kt + "VideoRecorder.kt");
        String rv = read(kt + "ReplayVideo.kt");
        check(main.contains("recorder.setWanted(want)") && main.contains("1 -> flightStats.armed()") && main.contains("2 -> recButtonOn") && main.contains("else -> false"), "armed mode follows the arm switch, button mode follows the button, off never records");
        check(main.contains("replayVideo.sync(r.positionMs(), r.playing(), r.speed())") && main.contains("bindReplayVideo(log)") && main.contains("replayVideo.unbind()"), "the replay binds, drives and releases the video window");
        check(cam.contains("\"recMode\", 0) != 0") && cam.contains("targets.add(recSurface)") && cam.contains("recorderFailed = true") && cam.contains("recorder?.release()"), "the camera adds the encoder only when recording is on, falls back without it, and frees it with the session");
        check(rec.contains("PARAMETER_KEY_REQUEST_SYNC_FRAME") && rec.contains("BUFFER_FLAG_KEY_FRAME") && rec.contains("MIN_FREE_BYTES"), "a file starts at a key frame and stops before the storage is full");
        check(rv.contains("SEEK_CLOSEST") && rv.contains("PlaybackParams") && rv.contains("\"videoSyncMs\""), "the video window seeks exactly, follows the speed, and remembers the timing nudge");
        check(rec.contains("RecordingStore.KEEP") && RecordingStore.KEEP >= 4, "old recordings are cleaned up");

        System.out.println(checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
    }
}
