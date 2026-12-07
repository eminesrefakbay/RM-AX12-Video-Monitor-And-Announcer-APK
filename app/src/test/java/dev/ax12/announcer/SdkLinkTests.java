// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

/** Tests of the SDK link choice (port and baud rate). Run: java dev.ax12.announcer.SdkLinkTests */
public final class SdkLinkTests {
    private static int checks, failures;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL: " + what); }
    }

    public static void main(String[] args) {
        check(SdkLink.DEFAULT == 1 && SdkLink.namesPort(SdkLink.DEFAULT), "the default is the named port ttyS0 (works on every start with the SDK build of 7 Dec 2026)");
        check(SdkLink.port(0).isEmpty() && SdkLink.baud(0) == SdkLink.SDK_DEFAULT_BAUD, "Automatic: no port, the SDK's own baud rate");
        check(SdkLink.port(1).equals("ttyS0") && SdkLink.baud(1) == 921600, "choice 1: ttyS0 at 921600, as in RadioMaster's example");
        check(!SdkLink.namesPort(0) && SdkLink.namesPort(1), "only the first choice scans");
        check(SdkLink.clamp(-1) == 1 && SdkLink.clamp(2) == 1 && SdkLink.clamp(99) == 1 && SdkLink.clamp(1) == 1 && SdkLink.clamp(0) == 0, "a value out of range falls back to the default; a stored Automatic stays");
        check(SdkLink.port(-5).equals("ttyS0") && SdkLink.baud(77) == 921600 && SdkLink.port(0).isEmpty(), "getters are safe for a damaged value (they use the default)");
        int c = SdkLink.DEFAULT;
        boolean[] seen = new boolean[SdkLink.COUNT];
        for (int i = 0; i < SdkLink.COUNT; i++) { seen[c] = true; c = SdkLink.next(c); }
        boolean all = true;
        for (boolean s : seen) all &= s;
        check(all && c == SdkLink.DEFAULT, "tapping visits every choice and comes back to the start");
        check(SdkLink.next(-3) == 0 && SdkLink.next(3) == 0 && SdkLink.next(1) == 0 && SdkLink.next(0) == 1, "next from a bad value starts from the default");
        check(SdkLink.label(1, "scan").equals("ttyS0 921600"), "label shows port and baud");
        check(SdkLink.label(0, "Automatic").equals("Automatic"), "label of the scanning choice is the supplied word");
        System.out.println("SdkLinkTests: " + checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
    }
}
