// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The thinking of the setup wizard, without any screen: the pages and how to move between them, a guess of the cell count from the
 * battery voltage, the battery profile and pack the answers make, and the learning of the arm switch from two snapshots of the channels.
 * Plain Java, tested on a PC.
 */
public final class WizardLogic {
    private WizardLogic() {}

    // ------------------------------------------------------------------ the pages

    public static final int WELCOME = 0, LANGUAGE = 1, VIDEO = 2, LINK = 3, AIRCRAFT = 4, ARM = 5, VOICE = 6, DONE = 7;
    public static final int PAGES = 8;

    public static boolean isFirst(int i) { return i <= 0; }
    public static boolean isLast(int i) { return i >= PAGES - 1; }
    public static int next(int i) { return Math.min(PAGES - 1, Math.max(0, i) + 1); }
    public static int back(int i) { return Math.max(0, Math.min(PAGES - 1, i) - 1); }
    /** A page number read from the settings: anything out of range starts at the beginning. */
    public static int clampPage(int i) { return i < 0 || i >= PAGES ? 0 : i; }

    // ------------------------------------------------------------------ the battery

    /** Highest volts per cell that a pack can have (a charged cell is at most 4.35 V; a little room for the reading). */
    public static final double MAX_CELL_V = 4.30;
    public static final double MIN_CELL_V = 3.0;
    /** Below this voltage nobody has a flight battery connected (the flight controller may run from USB). */
    public static final double MIN_PACK_V = 5.0;

    /**
     * The cell count that fits a battery voltage: the smallest count with at most 4.3 V a cell. 25.0 V gives 6, 12.4 V gives 3, 16.6 V gives 4.
     * @return 0 when no pack is connected (under 5 V), when the voltage does not fit one to twelve cells, or when a cell would be under 3.0 V
     */
    public static int guessCells(double volts) {
        if (Double.isNaN(volts) || volts < MIN_PACK_V) return 0;
        int n = (int) Math.ceil(volts / MAX_CELL_V - 1e-9);
        if (n < 1 || n > 12) return 0;
        return volts / n < MIN_CELL_V ? 0 : n;
    }

    public static String profileName(boolean liIon, int cells) {
        return (liIon ? "Li-ion " : "LiPo ") + cells + "S";
    }

    /** The limits of a kind of pack, the same as the two starting profiles: Li-ion lands at about 3.6 V a cell, LiPo about 3.75 V. */
    public static BatteryProfiles.Profile profileFor(boolean liIon, int cells) {
        int c = Math.max(1, Math.min(12, cells));
        return liIon ? new BatteryProfiles.Profile(profileName(true, c), c, 4.15, 3.70, 3.55)
                     : new BatteryProfiles.Profile(profileName(false, c), c, 4.15, 3.85, 3.70);
    }

    /**
     * Puts the profile into the list: the one with the same name is replaced, otherwise it is added (when the list is full, the last one goes).
     * @return the index of the profile in the list
     */
    public static int mergeProfile(List<BatteryProfiles.Profile> list, BatteryProfiles.Profile p) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name.equalsIgnoreCase(p.name)) { list.set(i, p.copy()); return i; }
        }
        if (list.size() >= BatteryProfiles.MAX) list.remove(list.size() - 1);
        list.add(p.copy());
        return list.size() - 1;
    }

    /** Puts a pack into the list in the same way; the capacity is kept in range (0 = not known). @return its index */
    public static int mergePack(List<Packs.Pack> list, String name, String profile, int mah) {
        String n = Packs.cleanName(name);
        if (n.isEmpty()) n = "Pack 1";
        int cap = Math.max(0, Math.min(Packs.MAX_MAH, mah));
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name.equalsIgnoreCase(n)) { list.set(i, new Packs.Pack(n, profile, cap)); return i; }
        }
        if (list.size() >= Packs.MAX) list.remove(list.size() - 1);
        list.add(new Packs.Pack(n, profile, cap));
        return list.size() - 1;
    }

    /** The capacity typed by the person: digits only, empty or nonsense means not known (0). */
    public static int parseMah(String text) {
        if (text == null) return 0;
        String d = text.trim().replaceAll("[^0-9]", "");
        if (d.isEmpty() || d.length() > 6) return 0;
        return Math.min(Packs.MAX_MAH, Integer.parseInt(d));
    }

    // ------------------------------------------------------------------ learning the arm switch

    /** Channels 1 to 4 are the sticks in the usual orders: the arm switch is looked for among 5 to 16. */
    public static final int FIRST_SWITCH_CHANNEL = 5;
    /** The smallest travel (microseconds) between the two positions that counts as a switch. */
    public static final double MIN_TRAVEL_US = 500;

    public static final int ARM_OK = 0, ARM_NO_CHANGE = 1, ARM_ARMS_LOW = 2, ARM_MISSING = 3;

    public static final class ArmResult {
        public final int status;
        public final int channel;
        public final int high, low;
        ArmResult(int status, int channel, int high, int low) { this.status = status; this.channel = channel; this.high = high; this.low = low; }
    }

    private static double ch(Map<String, Double> v, int n) {
        Double d = v == null ? null : v.get("ch" + n);
        return d == null ? Double.NaN : d;
    }

    /**
     * Compares the channels with the switch in the disarmed position and in the armed position, and finds the switch: the channel (5 to 16)
     * that moved the most. AX-HUD counts the aircraft as armed at or above a value, so a switch that is armed in its low position cannot be used as it is.
     * The thresholds sit at 75 % and 65 % of the travel, which is 1750 and 1650 for a switch that goes from 1000 to 2000.
     */
    public static ArmResult learnArm(Map<String, Double> disarmed, Map<String, Double> armed) {
        if (disarmed == null || armed == null || disarmed.isEmpty() || armed.isEmpty()) return new ArmResult(ARM_MISSING, 0, 0, 0);
        int best = 0;
        double bestMove = 0;
        for (int n = FIRST_SWITCH_CHANNEL; n <= 16; n++) {
            double a = ch(disarmed, n), b = ch(armed, n);
            if (Double.isNaN(a) || Double.isNaN(b)) continue;
            double move = Math.abs(b - a);
            if (move > bestMove) { bestMove = move; best = n; }
        }
        if (best == 0) return new ArmResult(ARM_MISSING, 0, 0, 0);
        if (bestMove < MIN_TRAVEL_US) return new ArmResult(ARM_NO_CHANGE, best, 0, 0);
        double a = ch(disarmed, best), b = ch(armed, best);
        if (b < a) return new ArmResult(ARM_ARMS_LOW, best, 0, 0);
        int high = round10(a + 0.75 * (b - a));
        int low = round10(a + 0.65 * (b - a));
        if (low >= high) low = high - 10;
        return new ArmResult(ARM_OK, best, high, low);
    }

    private static int round10(double v) { return (int) (Math.round(v / 10.0) * 10); }

    /** "AUX1" for channel 5 and so on, as the radio names them; empty for a channel that is not an aux channel. */
    public static String auxName(int channel) { return channel >= 5 && channel <= 16 ? "AUX" + (channel - 4) : ""; }

    // ------------------------------------------------------------------ small texts

    public static String volts(double v) { return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.1f", v); }
}
