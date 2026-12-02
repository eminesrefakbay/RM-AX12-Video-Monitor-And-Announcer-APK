// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** What the setup wizard needs from the app: the live radio values, whether the picture comes in, and a way to apply what it changed. */
interface WizardHost {
    fun numbers(): Map<String, Double>
    fun videoFlowing(): Boolean
    /** Reads the aircraft, battery and arm settings again (the flight statistics, the labels). */
    fun applySetup()
    fun settings(): SettingsHost
}

/**
 * The setup wizard: one card in the middle of the screen, eight short pages, each of which can be skipped. It shows on the first start
 * (in place of the text-only welcome guide) and from Settings > About. The video stays visible around the card, so the picture can be checked
 * while it is turned and fitted. The pages: welcome, language, video, radio link, aircraft and battery, arm switch (learned by flipping
 * it), announcements and a summary. The thinking is in WizardLogic; this class is the screen.
 */
class SetupWizard(private val activity: Activity, private val host: WizardHost, private val onFinished: () -> Unit) {
    val root = FrameLayout(activity)
    private val card = LinearLayout(activity)
    private val stepView = TextView(activity)
    private val titleView = TextView(activity)
    private val content = LinearLayout(activity)
    private val dots = LinearLayout(activity)
    private val skipButton = Button(activity)
    private val backButton = Button(activity)
    private val nextButton = Button(activity)
    private val density = activity.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    private var index = 0
    private var shown = false
    val isShowing: Boolean get() = shown

    // what a page shows live
    private var videoLine: TextView? = null
    private var linkLines: List<TextView> = emptyList()
    private var cellHint: TextView? = null

    // the aircraft page
    private var nameField: EditText? = null
    private var capacityField: EditText? = null
    private var typeButton: Button? = null
    private var cellsView: TextView? = null
    private var liIon = true
    private var cells = 6
    private var aircraftLoaded = false

    // the arm page
    private var disarmedShot: Map<String, Double>? = null
    private var armedShot: Map<String, Double>? = null
    private var armMessage: TextView? = null

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private val live = object : Runnable {
        override fun run() {
            if (!shown) return
            refreshLive()
            handler.postDelayed(this, 500)
        }
    }

    private fun skin() {
        root.setBackgroundColor(Sunlight.c(CardStyle.SEE_THROUGH))
        card.setBackgroundColor(Sunlight.c(CardStyle.PANEL))
        stepView.setTextColor(Sunlight.c(CardStyle.LABEL))
        titleView.setTextColor(Sunlight.c(Color.WHITE))
    }

    init {
        root.visibility = View.GONE
        root.isClickable = true
        root.elevation = dp(32).toFloat()           // above every other screen
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(24), dp(16), dp(24), dp(16))
        skin()

        val top = LinearLayout(activity)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        stepView.textSize = 12f
        top.addView(stepView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        skipButton.setOnClickListener { finish() }
        top.addView(skipButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(CardStyle.MIN_TOUCH_DP)))
        card.addView(top)

        titleView.textSize = 22f
        titleView.setTypeface(null, Typeface.BOLD)
        titleView.setPadding(0, dp(8), 0, dp(8))
        card.addView(titleView)

        content.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(activity)             // a language that needs more room scrolls instead of being cut
        scroll.addView(content)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(activity)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER_VERTICAL
        dots.orientation = LinearLayout.HORIZONTAL
        bottom.addView(dots, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        backButton.setOnClickListener { go(WizardLogic.back(index)) }
        nextButton.setOnClickListener { forward() }
        bottom.addView(backButton, LinearLayout.LayoutParams(dp(112), dp(CardStyle.MIN_TOUCH_DP)))
        bottom.addView(nextButton, LinearLayout.LayoutParams(dp(112), dp(CardStyle.MIN_TOUCH_DP)).also { it.leftMargin = dp(8) })
        card.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(16) })

        val metrics = activity.resources.displayMetrics
        root.addView(card, FrameLayout.LayoutParams(minOf(dp(640), (metrics.widthPixels * 0.86f).toInt()), minOf(dp(460), (metrics.heightPixels * 0.90f).toInt()), Gravity.CENTER))
    }

    /** @param resume true after the restart a language change makes: the wizard comes back on the page it was on */
    fun show(resume: Boolean) {
        skin()
        index = if (resume) WizardLogic.clampPage(Prefs.int(activity, "wizardPage", 0)) else 0
        aircraftLoaded = false
        disarmedShot = null
        armedShot = null
        Prefs.setBool(activity, "wizardOn", true)
        render()
        shown = true
        Anim.panelIn(root)
        handler.removeCallbacks(live)
        handler.postDelayed(live, 500)
    }

    /** The back key: one page back, and from the first page out of the wizard. */
    fun back() {
        if (WizardLogic.isFirst(index)) finish() else go(WizardLogic.back(index))
    }

    private fun forward() {
        if (WizardLogic.isLast(index)) { finish(); return }
        if (index == WizardLogic.AIRCRAFT && !applyAircraft()) return
        go(WizardLogic.next(index))
    }

    private fun go(page: Int) {
        index = page
        Prefs.setInt(activity, "wizardPage", index)
        render()
    }

    private fun finish() {
        if (!shown) return
        shown = false
        handler.removeCallbacks(live)
        Prefs.setBool(activity, "wizardOn", false)
        Prefs.setGuideSeen(activity, FirstRun.VERSION)
        Anim.panelOut(root)
        onFinished()
    }

    // ------------------------------------------------------------------ building a page

    private fun text(s: String, size: Int = 16, top: Int = 8): TextView {
        val t = TextView(activity)
        t.text = s
        t.textSize = size.toFloat()
        t.setTextColor(Sunlight.c(0xFFDDE3E8.toInt()))
        t.setLineSpacing(0f, 1.15f)
        t.setPadding(0, dp(top), 0, 0)
        content.addView(t)
        return t
    }

    private fun button(label: String, click: (Button) -> Unit): Button {
        val b = Button(activity)
        b.text = label
        b.setOnClickListener { click(b) }
        return b
    }

    private fun addButton(b: Button, top: Int = 8) {
        content.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(CardStyle.MIN_TOUCH_DP)).also { it.topMargin = dp(top) })
    }

    private fun render() {
        content.removeAllViews()
        videoLine = null
        linkLines = emptyList()
        cellHint = null
        nameField = null
        capacityField = null
        typeButton = null
        cellsView = null
        armMessage = null
        titleView.text = titleOf(index)
        stepView.text = tr("Step {0} of {1}", index + 1, WizardLogic.PAGES)
        when (index) {
            WizardLogic.WELCOME -> welcomePage()
            WizardLogic.LANGUAGE -> languagePage()
            WizardLogic.VIDEO -> videoPage()
            WizardLogic.LINK -> linkPage()
            WizardLogic.AIRCRAFT -> aircraftPage()
            WizardLogic.ARM -> armPage()
            WizardLogic.VOICE -> voicePage()
            else -> donePage()
        }
        skipButton.text = tr("Skip")
        skipButton.visibility = if (WizardLogic.isLast(index)) View.INVISIBLE else View.VISIBLE
        backButton.text = tr("Back")
        backButton.visibility = if (WizardLogic.isFirst(index)) View.INVISIBLE else View.VISIBLE
        nextButton.text = if (WizardLogic.isLast(index)) tr("Done") else tr("Next")
        CardStyle.fitText(titleView, 16, 22)
        dots.removeAllViews()
        for (i in 0 until WizardLogic.PAGES) {
            val d = View(activity)
            d.setBackgroundColor(if (i == index) Sunlight.c(CardStyle.ACCENT) else Sunlight.c(0x66B0BEC5))
            dots.addView(d, LinearLayout.LayoutParams(dp(8), dp(8)).also { it.rightMargin = dp(8) })
        }
        refreshLive()
        Look.apply(root)
    }

    private fun titleOf(page: Int): String = when (page) {
        WizardLogic.WELCOME -> tr("Set up AX-HUD")
        WizardLogic.LANGUAGE -> tr("Language")
        WizardLogic.VIDEO -> tr("Check the picture")
        WizardLogic.LINK -> tr("Check the radio link")
        WizardLogic.AIRCRAFT -> tr("Your aircraft and battery")
        WizardLogic.ARM -> tr("Find your arm switch")
        WizardLogic.VOICE -> tr("Announcements")
        else -> tr("All set")
    }

    // ------------------------------------------------------------------ the pages

    private fun welcomePage() {
        text(tr("This takes about two minutes. Every step can be skipped, and you can run it again from Settings, About."))
        text(tr("AX-HUD only reads from the radio. It never writes a setting to it."))
        text(tr("AX-HUD is an aid, not a safety system. Always fly within your local rules."), 16, 16)
    }

    private fun languagePage() {
        val h = host.settings()
        text(tr("Choose the language of the screen and of the voice. They can be different."))
        addButton(button(tr("Screen language: {0}", h.languageLabel())) {
            Prefs.setInt(activity, "wizardPage", index)       // the screen is built again in the new language: the wizard comes back to this page
            Prefs.setBool(activity, "wizardOn", true)
            h.cycleLanguage()
        })
        addButton(button(tr("Voice language: {0}", h.speechLanguageLabel())) { b ->
            h.cycleSpeechLanguage()
            b.text = tr("Voice language: {0}", h.speechLanguageLabel())
        })
        addButton(button(tr("Test the voice")) { h.speakTest() })
    }

    private fun videoPage() {
        val h = host.settings()
        videoLine = text("", 18)
        text(tr("The picture is behind this card. Turn it until it is the right way up, and choose whether it fits the screen or fills it."))
        addButton(button(tr("Turn the picture: {0} degrees", h.rotation())) { b ->
            h.rotateVideo()
            b.text = tr("Turn the picture: {0} degrees", h.rotation())
        })
        addButton(button(if (h.fill()) tr("The picture fills the screen") else tr("The picture fits the screen")) { b ->
            h.toggleFill()
            b.text = if (h.fill()) tr("The picture fills the screen") else tr("The picture fits the screen")
        })
        text(tr("No picture? Check the HDMI cable, that your goggles or video receiver are on, and that AX-HUD may use the camera (Android settings, Apps, AX-HUD, Permissions)."), 14, 12)
    }

    private fun linkPage() {
        text(tr("The first radio data comes about 12 seconds after the app opens. That wait is inside the RadioMaster SDK and is not an error."))
        val lines = ArrayList<TextView>()
        for (i in 0 until 4) lines.add(text("", 18, 12))
        linkLines = lines
        text(tr("Power the aircraft with a battery to see the battery and GPS values. You can go on without them."), 14, 12)
    }

    private fun aircraftPage() {
        if (!aircraftLoaded) {
            val p = Battery.active(activity)
            liIon = !p.name.startsWith("LiPo")
            cells = p.cells.coerceIn(1, 12)
            aircraftLoaded = true
        }
        text(tr("The name of the aircraft, and the battery you fly with. The battery sets the limits for the low and critical warnings."))
        val nf = EditText(activity)
        nf.setSingleLine(true)
        nf.hint = tr("Name of the aircraft")
        nf.filters = arrayOf(android.text.InputFilter.LengthFilter(AircraftStore.MAX_NAME))
        nf.setText(Aircraft.activeName(activity))
        content.addView(nf, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        nameField = nf

        val tb = button(batteryTypeLabel()) { b ->
            liIon = !liIon
            b.text = batteryTypeLabel()
        }
        typeButton = tb
        addButton(tb)

        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val cv = TextView(activity)
        cv.textSize = 18f
        cv.setTextColor(Sunlight.c(Color.WHITE))
        cv.gravity = Gravity.CENTER
        cellsView = cv
        row.addView(button("-") { cells = (cells - 1).coerceAtLeast(1); showCells() }, LinearLayout.LayoutParams(dp(CardStyle.MIN_TOUCH_DP), dp(CardStyle.MIN_TOUCH_DP)))
        row.addView(cv, LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(button("+") { cells = (cells + 1).coerceAtMost(12); showCells() }, LinearLayout.LayoutParams(dp(CardStyle.MIN_TOUCH_DP), dp(CardStyle.MIN_TOUCH_DP)))
        row.addView(button(tr("Read it from the battery")) { readCells() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(CardStyle.MIN_TOUCH_DP)).also { it.leftMargin = dp(12) })
        content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(8) })
        showCells()
        cellHint = text("", 14, 4)

        val cf = EditText(activity)
        cf.setSingleLine(true)
        cf.inputType = InputType.TYPE_CLASS_NUMBER
        cf.hint = tr("Capacity in mAh (optional)")
        val pk = Battery.activePack(activity)
        if (pk != null && pk.capacityMah > 0) cf.setText(pk.capacityMah.toString())
        content.addView(cf, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(8) })
        capacityField = cf
    }

    private fun batteryTypeLabel(): String = if (liIon) tr("Battery type: Li-ion") else tr("Battery type: LiPo")

    private fun showCells() { cellsView?.text = tr("{0} cells", cells) }

    private fun readCells() {
        val v = host.numbers()["vbat"] ?: Double.NaN
        val n = WizardLogic.guessCells(v)
        if (n == 0) {
            cellHint?.text = if (v.isNaN() || v < WizardLogic.MIN_PACK_V) tr("No battery is connected. Connect the flight battery and try again, or set the cells yourself.") else tr("That voltage does not fit a pack. Set the cells yourself.")
        } else {
            cells = n
            showCells()
            cellHint?.text = tr("The battery shows {0} V: that is {1} cells. A pack that is not full may show a lower count than it has, so check it.", WizardLogic.volts(v), n)
        }
    }

    /** Saves the name, the battery profile and the pack. @return false when something is wrong (a toast says what) and the page stays. */
    private fun applyAircraft(): Boolean {
        val store = Aircraft.store(activity)
        val wanted = AircraftStore.cleanName(nameField?.text?.toString() ?: "")
        if (wanted.isNotEmpty() && wanted != store.active().name) {
            val problem = store.rename(store.activeId(), wanted)
            if (problem != null) { Toasts.make(activity, problem, Toast.LENGTH_LONG).show(); return false }
            Aircraft.save(activity, store)
        }
        val profiles = ArrayList(Battery.profiles(activity))
        val profile = WizardLogic.profileFor(liIon, cells)
        val pi = WizardLogic.mergeProfile(profiles, profile)
        val bad = BatteryProfiles.validate(profiles)
        if (bad != null) { Toasts.make(activity, bad, Toast.LENGTH_LONG).show(); return false }
        Battery.setProfiles(activity, profiles)
        Prefs.setInt(activity, "batActive", pi)

        val packs = ArrayList(Battery.packs(activity))
        val current = Battery.activePack(activity)
        val mah = WizardLogic.parseMah(capacityField?.text?.toString() ?: "")
        val xi = WizardLogic.mergePack(packs, current?.name ?: "Pack 1", profile.name, mah)
        val badPacks = Packs.validate(packs)
        if (badPacks != null) { Toasts.make(activity, badPacks, Toast.LENGTH_LONG).show(); return false }
        Battery.setPacks(activity, packs)
        Prefs.setInt(activity, "packActive", xi)
        Battery.applyActivePack(activity)
        host.applySetup()
        return true
    }

    private fun armPage() {
        text(tr("Take the propellers off first. This only reads the radio: it does not arm the aircraft."))
        text(tr("Put the arm switch in the DISARMED position and touch the first button. Then put it in the ARMED position and touch the second."))
        addButton(button(tr("1. The switch is DISARMED")) {
            disarmedShot = HashMap(host.numbers())
            armEvaluate()
        })
        addButton(button(tr("2. The switch is ARMED")) {
            armedShot = HashMap(host.numbers())
            armEvaluate()
        })
        addButton(button(tr("Start again")) {
            disarmedShot = null
            armedShot = null
            armMessage?.text = armNow()
        })
        armMessage = text(armNow(), 16, 12)
    }

    private fun armNow(): String {
        val ch = Prefs.int(activity, "armCh", 5).coerceIn(1, 16)
        val aux = WizardLogic.auxName(ch)
        val now = if (aux.isEmpty()) tr("Now: channel {0}, armed at {1} or more.", ch, Prefs.int(activity, "armHigh", 1750))
                  else tr("Now: channel {0} ({1}), armed at {2} or more.", ch, aux, Prefs.int(activity, "armHigh", 1750))
        return now
    }

    private fun armEvaluate() {
        val d = disarmedShot
        val a = armedShot
        val msg = armMessage ?: return
        if (d == null && a == null) { msg.text = armNow(); return }
        if (d == null) { msg.text = tr("Now put the switch in the DISARMED position and touch the first button."); return }
        if (a == null) { msg.text = tr("Now put the switch in the ARMED position and touch the second button."); return }
        val r = WizardLogic.learnArm(d, a)
        when (r.status) {
            WizardLogic.ARM_OK -> {
                Prefs.setInt(activity, "armCh", r.channel)
                Prefs.setInt(activity, "armHigh", r.high)
                Prefs.setInt(activity, "armLow", r.low)
                host.applySetup()
                val aux = WizardLogic.auxName(r.channel)
                msg.text = tr("Found it: channel {0} ({1}). Armed at {2} or more, disarmed below {3}. Saved.", r.channel, aux, r.high, r.low)
            }
            WizardLogic.ARM_NO_CHANGE -> msg.text = tr("No switch moved. Make sure you flipped the arm switch between the two touches, and try again.")
            WizardLogic.ARM_ARMS_LOW -> msg.text = tr("Channel {0} is lower when armed. AX-HUD needs the armed position to be the higher value. Reverse the channel in the radio, or use the other end of the switch, and try again.", r.channel)
            else -> msg.text = tr("No radio data yet. Wait about 12 seconds after the app opens and try again.")
        }
    }

    private fun voicePage() {
        val h = host.settings()
        text(tr("AX-HUD speaks from rules: it says when you arm, when the battery is low, when the link is weak and which flight mode you are in."))
        addButton(button(if (h.speechOn()) tr("Speech is on") else tr("Speech is off")) { b ->
            h.setSpeechOn(!h.speechOn())
            b.text = if (h.speechOn()) tr("Speech is on") else tr("Speech is off")
        })
        addButton(button(tr("Test the voice")) { h.speakTest() })
        text(tr("You can change every rule later, in the MENU under Sound rules."), 14, 12)
    }

    private fun donePage() {
        val h = host.settings()
        text(tr("Your setup:"))
        val ch = Prefs.int(activity, "armCh", 5).coerceIn(1, 16)
        val aux = WizardLogic.auxName(ch)
        text(tr("Aircraft: {0}", Aircraft.activeName(activity)), 16, 4)
        text(tr("Battery: {0}", Battery.label(activity)), 16, 4)
        text(if (aux.isEmpty()) tr("Arm switch: channel {0}", ch) else tr("Arm switch: channel {0} ({1})", ch, aux), 16, 4)
        text(tr("Voice: {0}", if (h.speechOn()) h.speechLanguageLabel() else tr("Off")), 16, 4)
        text(tr("Before your first flight, check the picture and the voice on the bench, read the pre-flight check on the screen, and fly only within your local rules and approvals."), 16, 16)
        text(tr("Also in the MENU: the Map + video page, and flight logs. Video recording is a test option under Settings, Expert."), 14, 12)
    }

    // ------------------------------------------------------------------ what changes while the page is open

    private fun refreshLive() {
        val v = videoLine
        if (v != null) v.text = if (host.videoFlowing()) tr("Picture: coming in") else tr("Picture: none yet")
        if (linkLines.size == 4) {
            val n = host.numbers()
            val got = n.containsKey("up_lq") || n.containsKey("ch1")
            linkLines[0].text = if (got) tr("Radio data: received") else tr("Radio data: waiting")
            val lq = n["up_lq"]
            val vb = n["vbat"]
            val gs = n["sats"]
            linkLines[1].text = if (lq != null) tr("Link quality: {0} %", Math.round(lq)) else tr("Link quality: none yet")
            linkLines[2].text = if (vb != null) tr("Battery: {0} V", WizardLogic.volts(vb)) else tr("Battery: none yet")
            linkLines[3].text = if (gs != null) tr("GPS: {0} satellites", Math.round(gs)) else tr("GPS: none yet")
        }
    }
}
