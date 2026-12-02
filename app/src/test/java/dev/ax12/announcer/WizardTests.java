// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests of the setup wizard: the pages, the cell guess, the profile and pack it makes and the learning of the arm switch. */
public class WizardTests {
    static int failures = 0, checks = 0;
    static void check(boolean ok, String what) { checks++; if (!ok) { failures++; System.out.println("FAIL: " + what); } }

    static Map<String, Double> chs(double ch5, double ch6, double ch9) {
        Map<String, Double> m = new HashMap<String, Double>();
        for (int i = 1; i <= 16; i++) m.put("ch" + i, 1500.0);
        m.put("ch5", ch5); m.put("ch6", ch6); m.put("ch9", ch9);
        return m;
    }

    static String read(String p) throws Exception { return new String(Files.readAllBytes(Paths.get(p)), StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception {
        // ---------- pages
        check(WizardLogic.PAGES == 8 && WizardLogic.isFirst(0) && !WizardLogic.isFirst(1) && WizardLogic.isLast(7) && !WizardLogic.isLast(6), "eight pages, first and last");
        check(WizardLogic.next(0) == 1 && WizardLogic.next(7) == 7 && WizardLogic.back(0) == 0 && WizardLogic.back(7) == 6, "next and back stay inside the wizard");
        check(WizardLogic.clampPage(-3) == 0 && WizardLogic.clampPage(99) == 0 && WizardLogic.clampPage(4) == 4, "a bad saved page starts at the beginning");
        int i = 0, steps = 0;
        while (!WizardLogic.isLast(i)) { i = WizardLogic.next(i); steps++; }
        check(steps == 7, "the last page is seven steps from the first");

        // ---------- cells from the voltage
        check(WizardLogic.guessCells(25.0) == 6 && WizardLogic.guessCells(25.2) == 6 && WizardLogic.guessCells(22.2) == 6, "25 V, 25.2 V and a tired 22.2 V are 6S");
        check(WizardLogic.guessCells(16.8) == 4 && WizardLogic.guessCells(12.6) == 3 && WizardLogic.guessCells(8.4) == 2 && WizardLogic.guessCells(33.6) == 8, "full 4S, 3S, 2S and 8S packs");
        check(WizardLogic.guessCells(4.2) == 0 && WizardLogic.guessCells(0) == 0 && WizardLogic.guessCells(Double.NaN) == 0, "no pack under 5 V (USB power) and no reading");
        check(WizardLogic.guessCells(60.0) == 0, "more than twelve cells is not guessed");
        check(WizardLogic.guessCells(6.0) == 2 && WizardLogic.guessCells(5.2) == 0, "a small pack is found, and a dead 2S pack (5.2 V) is not guessed");

        // ---------- the profile
        BatteryProfiles.Profile li = WizardLogic.profileFor(true, 6), lp = WizardLogic.profileFor(false, 4);
        check(li.name.equals("Li-ion 6S") && li.cells == 6 && li.low == 3.70 && li.crit == 3.55 && li.full == 4.15, "Li-ion limits");
        check(lp.name.equals("LiPo 4S") && lp.cells == 4 && lp.low == 3.85 && lp.crit == 3.70, "LiPo limits");
        List<BatteryProfiles.Profile> list = new ArrayList<BatteryProfiles.Profile>();
        for (BatteryProfiles.Profile p : BatteryProfiles.defaults()) list.add(p);
        check(BatteryProfiles.validate(list) == null && BatteryProfiles.validate(java.util.Collections.singletonList(li)) == null, "the profiles pass the app's own check");
        int idx = WizardLogic.mergeProfile(list, WizardLogic.profileFor(true, 6));
        check(idx == 0 && list.size() == 2, "the same profile is replaced, not added twice");
        idx = WizardLogic.mergeProfile(list, WizardLogic.profileFor(false, 4));
        check(idx == 2 && list.size() == 3 && BatteryProfiles.validate(list) == null, "a new profile is added");
        while (list.size() < BatteryProfiles.MAX) list.add(new BatteryProfiles.Profile("X" + list.size(), 3, 4.15, 3.85, 3.70));
        idx = WizardLogic.mergeProfile(list, WizardLogic.profileFor(true, 7));
        check(list.size() == BatteryProfiles.MAX && idx == BatteryProfiles.MAX - 1 && list.get(idx).name.equals("Li-ion 7S"), "a full list loses its last profile");

        // ---------- the pack
        List<Packs.Pack> packs = new ArrayList<Packs.Pack>();
        int pi = WizardLogic.mergePack(packs, "Pack 1", "Li-ion 6S", 5000);
        check(pi == 0 && packs.size() == 1 && packs.get(0).capacityMah == 5000 && packs.get(0).profile.equals("Li-ion 6S"), "a pack is made");
        pi = WizardLogic.mergePack(packs, "pack 1", "LiPo 6S", 1300);
        check(pi == 0 && packs.size() == 1 && packs.get(0).capacityMah == 1300 && packs.get(0).profile.equals("LiPo 6S"), "the pack with the same name is updated");
        pi = WizardLogic.mergePack(packs, "", "Li-ion 6S", 99999);
        check(pi == 0 && packs.size() == 1 && packs.get(0).name.equals("Pack 1") && packs.get(0).capacityMah == Packs.MAX_MAH, "an empty name becomes Pack 1 (replacing the one with that name) and the capacity is limited");
        check(Packs.validate(packs) == null, "the packs pass the app's own check");
        check(WizardLogic.parseMah("5000") == 5000 && WizardLogic.parseMah(" 5 000 mAh ") == 5000 && WizardLogic.parseMah("") == 0 && WizardLogic.parseMah("abc") == 0 && WizardLogic.parseMah("99999999") == 0 && WizardLogic.parseMah("40000") == Packs.MAX_MAH, "the capacity text");

        // ---------- the arm switch
        WizardLogic.ArmResult r = WizardLogic.learnArm(chs(1000, 1500, 1500), chs(2000, 1500, 1500));
        check(r.status == WizardLogic.ARM_OK && r.channel == 5 && r.high == 1750 && r.low == 1650, "a 1000 to 2000 switch on channel 5 gives the starting thresholds");
        r = WizardLogic.learnArm(chs(1500, 1500, 1000), chs(1500, 1500, 2000));
        check(r.status == WizardLogic.ARM_OK && r.channel == 9 && r.high == 1750, "a switch on channel 9 is found");
        r = WizardLogic.learnArm(chs(1000, 1500, 1500), chs(2000, 1700, 1500));
        check(r.channel == 5, "when two channels moved, the one that moved most wins");
        r = WizardLogic.learnArm(chs(1500, 1500, 1500), chs(1500, 1520, 1500));
        check(r.status == WizardLogic.ARM_NO_CHANGE, "no switch moved enough");
        r = WizardLogic.learnArm(chs(2000, 1500, 1500), chs(1000, 1500, 1500));
        check(r.status == WizardLogic.ARM_ARMS_LOW && r.channel == 5, "a switch that arms in its low position is reported");
        r = WizardLogic.learnArm(chs(1000, 1500, 1500), new HashMap<String, Double>());
        check(r.status == WizardLogic.ARM_MISSING, "no channel values yet");
        Map<String, Double> sticks1 = chs(1500, 1500, 1500), sticks2 = chs(1500, 1500, 1500);
        sticks1.put("ch1", 1000.0); sticks2.put("ch1", 2000.0);
        check(WizardLogic.learnArm(sticks1, sticks2).status == WizardLogic.ARM_MISSING || WizardLogic.learnArm(sticks1, sticks2).status == WizardLogic.ARM_NO_CHANGE, "the sticks (channels 1 to 4) are not taken for the switch");
        r = WizardLogic.learnArm(chs(1000, 1500, 1500), chs(1500, 1500, 1500));
        check(r.status == WizardLogic.ARM_OK && r.high == 1380 && r.low == 1330 && r.high > r.low, "a switch with a short travel keeps the high above the low");
        check(WizardLogic.auxName(5).equals("AUX1") && WizardLogic.auxName(9).equals("AUX5") && WizardLogic.auxName(3).isEmpty(), "AUX names");

        // ---------- the pieces are in place (the Kotlin cannot be compiled here)
        String dir = "app/src/main/java/dev/ax12/announcer/";
        String wiz = read(dir + "SetupWizard.kt");
        String main = read(dir + "MainActivity.kt");
        String panel = read(dir + "SettingsPanel.kt");
        check(wiz.contains("WizardLogic.learnArm") && wiz.contains("WizardLogic.guessCells") && wiz.contains("WizardLogic.mergeProfile") && wiz.contains("WizardLogic.mergePack"), "the screen uses the tested logic");
        check(wiz.contains("\"wizardPage\"") && wiz.contains("Prefs.setGuideSeen"), "the page is remembered across the restart a language change makes, and the guide is marked as seen");
        check(wiz.contains("propellers"), "the arm step reminds to take the propellers off");
        check(main.contains("setupWizard.show(false)") && main.contains("override fun openWizard()") && panel.contains("host.openWizard()"), "the wizard opens on the first start and from Settings");
        check(main.contains("setupWizard.isShowing") && main.contains("setupWizard.back()"), "the back key and the overlay check know the wizard");
        String file = read(dir + "SettingsFile.java");
        check(file.contains("\"wizardPage\"") && file.contains("\"wizardOn\""), "the settings file knows the wizard's two keys");
        String first = read(dir + "FirstRun.java");
        check(first.contains("ten tiles") && first.contains("Map + video") && !first.contains("nine tiles"), "the welcome guide counts ten tiles");

        System.out.println("WizardTests: " + checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
    }
}
