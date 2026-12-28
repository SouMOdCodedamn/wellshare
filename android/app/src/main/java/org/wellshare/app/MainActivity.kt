package org.wellshare.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import java.text.DateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Date

class MainActivity : Activity() {

    companion object {
        const val ACTION_SOS = "org.wellshare.app.SOS"
        const val ACTION_INSTALL_UPDATE = "org.wellshare.app.INSTALL_UPDATE"

        /** True while WellShare is on screen (Android only lets it show the install screen then). */
        @Volatile var visible = false
        private const val REQ_SAFETY = 7
        private const val REQ_NOTIFY = 9
        private const val REQ_LOCK = 11

        /**
         * "Stop sharing on this phone" in Settings is hidden. If you show it again, also change
         * HOW_TO_STOP and PRIVACY.md, so students are always told the way that really works.
         */
        private const val SHOW_STOP_SHARING = false
        private const val HOW_TO_STOP = "To stop sharing, ask your mentor or uninstall WellShare."
    }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())

    /** SOS was asked for from the notification. */
    private var sosRequested = false
    /** "Install update" was tapped in the notification. */
    private var installRequested = false
    /** The SOS screen is showing; keep it until the student closes it. */
    @Volatile private var sosActive = false

    private var tab = 0
    /** The day opened from the week chart; null means today. */
    private var pickedDay: LocalDate? = null
    private var agreedLater = false
    /** Last seven days, loaded in the background. */
    @Volatile private var days: List<DayUsage> = emptyList()
    private var scroll: ScrollView? = null
    /** One of the four tabs is showing (not a setup step, the SOS screen or a request). */
    private var onTab = false
    private var insetPad = intArrayOf(0, 0, 0, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Ui.theme(this))
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: 0
        pickedDay = savedInstanceState?.getString("day")?.let { LocalDate.parse(it) }
        ui = Ui(this)
        prefs = Prefs(this)
        if (intent?.action == ACTION_SOS) sosRequested = true
        if (intent?.action == ACTION_INSTALL_UPDATE) installRequested = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        pickedDay?.let { outState.putString("day", it.toString()) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_SOS) sosRequested = true
        if (intent.action == ACTION_INSTALL_UPDATE) installRequested = true
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (!sosActive) render()
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    /** Picks the right screen for where the student is in setup. */
    private fun render() {
        if (!prefs.isRegistered) {
            when {
                !prefs.consented -> showConsent()
                !UsageCollector.hasUsageAccess(this) -> showUsageAccess()
                !Watcher.isEnabled(this) -> showAccessibility()
                else -> showRegister()
            }
            return
        }
        if (!prefs.safetyAsked) { showSafety(); return }
        if (!prefs.controlsAccepted && !agreedLater) { showNewControls(); return }
        if (!prefs.backgroundAsked && !runsInBackground()) { showBackground(); return }
        if (!prefs.updatesAsked && Updater.enabled && !Updater.canInstall(this)) { showUpdates(); return }
        // An SOS never waits for this optional step.
        if (!prefs.lockAsked && !sosRequested && !UninstallLock.isOn(this)) { showLockSetup(); return }
        showTab()
        loadInBackground()
        if (sosRequested) {
            sosRequested = false
            confirmSos()
        } else if (installRequested) {
            installRequested = false
            tab = 3
            showTab()
            installUpdate()
        }
    }

    private fun setScreen(content: LinearLayout, nav: View? = null, keepScroll: Boolean = false) {
        val y = if (keepScroll) scroll?.scrollY ?: 0 else 0
        val sv = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        scroll = sv
        onTab = nav != null
        val root = ui.column().apply {
            setBackgroundColor(ui.bg)
            setPadding(insetPad[0], insetPad[1], insetPad[2], insetPad[3])
            addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            if (nav != null) { addView(ui.divider()); addView(nav, ui.fullWidth()) }
        }
        // Keep content clear of the status bar / navigation bar (Android 15 draws edge-to-edge).
        root.setOnApplyWindowInsetsListener { v, insets ->
            insetPad = if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                intArrayOf(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                intArrayOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            v.setPadding(insetPad[0], insetPad[1], insetPad[2], insetPad[3])
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        if (y > 0) sv.post { sv.scrollTo(0, y) }
    }

    /** A setup step: what it is, why, and what to tap. */
    private fun setupPage(step: Int, title: String, text: String): LinearLayout {
        val col = ui.column(24)
        if (step > 0) {
            col.addView(ui.steps(step, 5), ui.fullWidth())
            col.addView(ui.gap(10))
            col.addView(ui.small("Step $step of 5"))
        }
        col.addView(ui.gap(6))
        col.addView(ui.title(title))
        col.addView(ui.gap(10))
        col.addView(ui.body(text))
        col.addView(ui.gap(18))
        return col
    }

    private fun section(title: String, items: List<String>): LinearLayout = ui.column().apply {
        addView(ui.heading(title))
        addView(ui.gap(6))
        items.forEach { t ->
            addView(ui.divider())
            addView(ui.body(t).apply { setPadding(0, ui.dp(10), 0, ui.dp(10)) })
        }
        addView(ui.gap(18))
    }

    private fun numbered(items: List<String>): LinearLayout = ui.panel().apply {
        items.forEachIndexed { i, t ->
            addView(ui.row().apply {
                gravity = Gravity.TOP
                setPadding(0, ui.dp(5), 0, ui.dp(5))
                addView(ui.label("${i + 1}", 15.5f, ui.accent, ui.semibold), LinearLayout.LayoutParams(ui.dp(24), LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(ui.body(t), ui.weight())
            }, ui.fullWidth())
        }
    }

    // ---------- 1. Consent ----------

    private val mentorCan = listOf(
        "Set quiet hours, like bedtime or study time, when only the apps they allow will open.",
        "Set a daily time limit for the whole phone or for single apps.",
        "Block apps and websites.",
        "Answer when you ask for more time.",
    )
    private val mentorSees = listOf(
        "Screen time, unlocks and use after midnight, per day",
        "Time in your top 20 apps, and your top websites in Chrome and similar browsers: site names only, like youtube.com",
        "Whether WellShare's permissions are on",
        "Your name, roll number and phone model",
        "Your location, only when you press SOS",
        "Your uninstall password, only if you choose to set one, and when a wrong one is typed",
    )
    private val neverCollected = listOf(
        "Messages, photos, contacts or call logs",
        "Full web addresses, searches, passwords, or what you type, watch or read",
        "Your location at any other time",
    )
    private val alwaysWorks = "Phone calls, SMS, the alarm clock, Settings and SOS always work."

    private fun showConsent() {
        val col = setupPage(1, "Share your phone use with your mentor",
            "WellShare sends a summary of your phone use to your mentor every hour, so you can talk about it together. You see the same numbers here.")
        col.addView(section("What your mentor sees", mentorSees), ui.fullWidth())
        col.addView(section("What your mentor can do", mentorCan + alwaysWorks), ui.fullWidth())
        col.addView(section("Never collected", neverCollected), ui.fullWidth())
        val agree = CheckBox(this).apply {
            text = "I agree. $HOW_TO_STOP"
            setTextColor(ui.ink)
            typeface = ui.regular
            textSize = 15.5f
            minHeight = ui.dp(48)
            buttonTintList = android.content.res.ColorStateList.valueOf(ui.accent)
        }
        col.addView(agree)
        col.addView(ui.gap(14))
        col.addView(ui.button("Continue") {
            if (!agree.isChecked) {
                toast("Please tick the box to agree first.")
            } else {
                prefs.consented = true
                prefs.controlsAccepted = true
                render()
            }
        }, ui.fullWidth())
        setScreen(col)
    }

    /** For students who joined before version 1.0: the mentor can now do more, so ask again. */
    private fun showNewControls() {
        val col = setupPage(0, "What's new in WellShare",
            "WellShare has a new look, and your mentor has new tools. They only start working on this phone after you agree.")
        col.addView(section("Your mentor can now", mentorCan), ui.fullWidth())
        col.addView(ui.small(alwaysWorks + " What WellShare collects hasn't changed. If you don't agree, your mentor will see that the new controls aren't active. $HOW_TO_STOP"))
        col.addView(ui.gap(20))
        col.addView(ui.button("I agree") {
            prefs.controlsAccepted = true
            render()
            runSync {}
        }, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("Not now", primary = false) { agreedLater = true; render() }, ui.fullWidth())
        setScreen(col)
    }

    // ---------- 2. Usage access ----------

    private fun showUsageAccess() {
        val col = setupPage(2, "Allow usage access", "Android keeps the screen-time record that Digital Wellbeing shows. WellShare needs permission to read it.")
        col.addView(numbered(listOf("Tap the button below", "Find WellShare in the list and tap it", "Turn on \"Permit usage access\"", "Come back here")), ui.fullWidth())
        col.addView(ui.gap(18))
        col.addView(ui.button("Open usage access settings") { openUsageSettings() }, ui.fullWidth())
        col.addView(ui.gap(28))
        col.addView(restrictedHelp(), ui.fullWidth())
        setScreen(col)
    }

    private fun openUsageSettings() {
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))
        val generic = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        try {
            startActivity(direct)
        } catch (_: Exception) {
            try { startActivity(generic) } catch (_: Exception) { toast("Open Settings > Apps > Special access > Usage access") }
        }
    }

    /** Android 13+ blocks some switches for apps installed from a downloaded APK until the user allows it. */
    private fun restrictedHelp(): LinearLayout = ui.column().apply {
        addView(ui.heading("Switch greyed out?"))
        addView(ui.gap(4))
        addView(ui.small("Android does this for apps installed from a download. Tap \"Open app info\", then ⋮ in the top corner, then \"Allow restricted settings\". After that, try again."))
        addView(ui.gap(12))
        addView(ui.button("Open app info", primary = false) { openAppInfo() }, ui.fullWidth())
    }

    private fun openAppInfo() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            toast("Open Settings > Apps > WellShare")
        }
    }

    // ---------- 3. Accessibility (app timers + websites) ----------

    private fun showAccessibility() {
        val col = setupPage(3, "Turn on limits and quiet hours", "Android's Accessibility setting lets WellShare close apps and websites when your mentor's rules say so, and note the site name in your browser. It never reads messages, passwords or what you type.")
        col.addView(numbered(listOf("Tap the button below", "Tap \"Installed apps\" or \"Downloaded apps\" (some phones skip this)", "Tap WellShare, turn on \"Use WellShare\", then Allow", "Come back here")), ui.fullWidth())
        col.addView(ui.gap(18))
        col.addView(ui.button("Open Accessibility settings") { openAccessibilitySettings() }, ui.fullWidth())
        col.addView(ui.gap(28))
        col.addView(restrictedHelp(), ui.fullWidth())
        setScreen(col)
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            toast("Open Settings > Accessibility > WellShare")
        }
    }

    // ---------- 4. Register ----------

    private fun showRegister() {
        val col = setupPage(4, "Join your mentor's group", "This phone will be linked to you only. One phone can belong to one student.")
        prefs.lastError?.let {
            col.addView(ui.small(it, ui.warn))
            col.addView(ui.gap(12))
        }

        val code = ui.input("Group code (from your mentor)", caps = true)
        val name = ui.input("Full name")
        val roll = ui.input("Roll number", caps = true)
        col.addView(code, ui.fullWidth()); col.addView(ui.gap(12))
        col.addView(name, ui.fullWidth()); col.addView(ui.gap(12))
        col.addView(roll, ui.fullWidth()); col.addView(ui.gap(12))

        val status = ui.small("")
        col.addView(status)
        col.addView(ui.gap(12))
        val spinner = ProgressBar(this).apply { visibility = View.GONE }
        col.addView(spinner)

        lateinit var submit: View
        submit = ui.button("Register this phone") {
            val c = code.text.toString().trim()
            val n = name.text.toString().trim()
            val r = roll.text.toString().trim()
            if (c.isEmpty() || n.length < 2 || r.isEmpty()) {
                status.setTextColor(ui.error); status.text = "Please fill in all three fields."
                return@button
            }
            submit.isEnabled = false
            spinner.visibility = View.VISIBLE
            status.setTextColor(ui.muted); status.text = "Registering…"
            Thread {
                try {
                    val device = DeviceId.get(this)
                    val reg = Api.register(c, n, r, device, "${Build.MANUFACTURER} ${Build.MODEL}",
                        Build.VERSION.RELEASE ?: "", BuildConfig.VERSION_NAME)
                    prefs.token = reg.token
                    prefs.deviceHash = device.hash
                    prefs.fullName = reg.fullName
                    prefs.rollNo = reg.rollNo
                    prefs.groupName = reg.groupName
                    prefs.sosPhone = reg.sosPhone
                    prefs.limits = reg.limits
                    RulesStore.save(this, reg.rules)
                    prefs.lastError = null
                    Sync.schedule(this)
                    main.post {
                        if (reg.relinked) toast("Welcome back, ${reg.fullName}. This phone is linked to you again.")
                        render()
                    }
                } catch (e: Api.ApiError) {
                    main.post {
                        submit.isEnabled = true; spinner.visibility = View.GONE
                        status.setTextColor(ui.error); status.text = e.message
                    }
                } catch (e: Exception) {
                    main.post {
                        submit.isEnabled = true; spinner.visibility = View.GONE
                        status.setTextColor(ui.error); status.text = "Couldn't register: ${e.javaClass.simpleName}"
                    }
                }
            }.start()
        }
        col.addView(submit, ui.fullWidth())
        setScreen(col)
    }

    // ---------- 5. SOS + notifications ----------

    private fun safetyPermissions(): Array<String> = buildList {
        add(Manifest.permission.CALL_PHONE)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private fun showSafety() {
        val col = setupPage(5, "Set up SOS", "In an emergency, the SOS button calls your mentor straight away and sends them an alert with your location.")
        col.addView(section("WellShare will ask to", listOf(
            "Make phone calls, so SOS can call your mentor without extra taps",
            "Use your location, only at the moment you press SOS",
            "Show notifications, for the quick SOS button and answers from your mentor",
        )), ui.fullWidth())
        col.addView(ui.button("Allow") { requestPermissions(safetyPermissions(), REQ_SAFETY) }, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("Skip for now", primary = false) {
            prefs.safetyAsked = true
            render()
        }, ui.fullWidth())
        setScreen(col)
    }

    @Deprecated("Activity API")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_SAFETY) prefs.safetyAsked = true
        Notify.showSharing(this)
        if (!sosActive) render()
    }

    // ---------- Run in the background ----------

    /** True when Android's battery optimisation won't hold back WellShare's hourly sync. */
    private fun runsInBackground(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    private fun askBackground() {
        prefs.backgroundAsked = true
        try {
            @Suppress("BatteryLife")
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) { openAppInfo() }
        }
    }

    private fun showBackground() {
        val col = setupPage(0, "Let WellShare run in the background",
            "So your reports go out every hour and your mentor's answers reach you quickly. Android otherwise delays apps you don't open often, sometimes for days.")
        col.addView(ui.button("Allow") { askBackground() }, ui.fullWidth())
        col.addView(ui.gap(28))
        col.addView(ui.heading("Xiaomi, Redmi, Poco, Realme, Oppo, Vivo or OnePlus?"))
        col.addView(ui.gap(4))
        col.addView(ui.small("These phones have an extra battery saver. After tapping Allow:"))
        col.addView(ui.gap(10))
        col.addView(numbered(listOf("Tap \"Open app info\" below", "Battery (or Battery saver), then No restrictions or Unrestricted", "If you see \"Autostart\", turn it on")), ui.fullWidth())
        col.addView(ui.gap(12))
        col.addView(ui.button("Open app info", primary = false) { openAppInfo() }, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("Done", primary = false) {
            prefs.backgroundAsked = true
            render()
        }, ui.fullWidth())
        setScreen(col)
    }

    // ---------- Uninstall password ----------

    /** Optional: the student picks a password, then confirms on Android's own page. */
    private fun showLockSetup() {
        val col = setupPage(0, "Add an uninstall password?",
            "On a hard day it's easy to remove WellShare and regret it later. A password gives you a moment to think first. It's your choice, and you can turn it off with the same password.")
        // Shown while typing: the mentor can see it anyway, and a typo would lock the student out.
        val input = ui.input("Choose a password", maxLength = LockMath.MAX_LENGTH).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = ui.regular
        }
        col.addView(input, ui.fullWidth())
        col.addView(ui.link("Suggest one for me") { input.setText(LockMath.suggest()); input.setSelection(input.text.length) }.apply { setPadding(0, ui.dp(10), ui.dp(10), ui.dp(10)) })
        val status = ui.small("", ui.error)
        col.addView(status)
        col.addView(ui.small("Your mentor can see this password. Don't use one from your bank, UPI, email or phone lock.", ui.warn))
        col.addView(ui.gap(20))
        col.addView(section("How your mentor can help", listOf(
            "If you forget the password, they can tell you, or turn it off for you.",
            "They hear about it when a wrong password is typed, so they can check in with you. What was typed is never sent.",
            "After ${LockMath.TRIES} wrong tries there's a 24-hour break. They can end it any time.",
        )), ui.fullWidth())
        lateinit var set: View
        set = ui.button("Set password") {
            val typed = input.text.toString().trim()
            val problem = LockMath.problem(typed)
            if (problem != null) { status.text = problem; return@button }
            set.isEnabled = false
            Thread {
                UninstallLock.choose(this, typed) // slow on purpose
                main.post {
                    prefs.lockAsked = true
                    try {
                        @Suppress("DEPRECATION")
                        startActivityForResult(UninstallLock.activateIntent(this), REQ_LOCK)
                    } catch (_: Exception) {
                        UninstallLock.forget(this)
                        toast("This phone doesn't support an uninstall password.")
                        render()
                    }
                }
            }.start()
        }
        col.addView(set, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("No thanks", primary = false) {
            prefs.lockAsked = true
            render()
        }, ui.fullWidth())
        setScreen(col)
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_LOCK) return
        if (UninstallLock.isOn(this)) { toast("Uninstall password is on."); runSync {} }
        else { UninstallLock.forget(this); toast("No password set. You can add one later in Settings.") }
    }

    private fun lockSection(col: LinearLayout) {
        val on = UninstallLock.isOn(this)
        val lock = block(col, "Uninstall password", when {
            !on -> "Off. You can add one to give yourself a moment before removing WellShare."
            Watcher.isEnabled(this) -> "On. Your mentor can see it and help if you forget it."
            else -> "On, but it won't be asked for until you turn on WellShare in Accessibility."
        })
        lock.addView(ui.button(if (on) "Turn off" else "Add a password", primary = false) {
            if (on) startActivity(UnlockActivity.intent(this, guard = false)) else showLockSetup()
        }, ui.fullWidth())
    }

    // ---------- Updates ----------

    private fun openInstallPermission() {
        prefs.updatesAsked = true
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            openAppInfo()
        }
    }

    private fun showUpdates() {
        val col = setupPage(0, "Get updates automatically",
            "New versions of WellShare install by themselves, so you never have to download a file again. Android asks you to allow this once.")
        col.addView(section("Good to know", listOf(
            "WellShare only installs its own updates, from your programme's official page.",
            "Each update is checked before it installs, and Android only accepts it if it is signed with the same key as this app.",
            "Your registration and history are kept.",
        )), ui.fullWidth())
        col.addView(ui.small("On the next screen, turn on \"Allow from this source\", then come back."))
        col.addView(ui.gap(12))
        col.addView(ui.button("Allow") { openInstallPermission() }, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("Skip for now", primary = false) {
            prefs.updatesAsked = true
            render()
        }, ui.fullWidth())
        setScreen(col)
    }

    /** Installs a downloaded update, or looks for one first. */
    private fun installUpdate() {
        Updater.cancelNotification(this)
        Thread {
            val started = try { Updater.installReady(this) } catch (_: Exception) { false }
            if (!started) Updater.check(this)
            redraw()
        }.start()
        watchUpdate()
    }

    /** Redraws the update section while a download is running. */
    private fun watchUpdate() {
        main.postDelayed({
            if (sosActive || !visible || !onTab || tab != 3) return@postDelayed
            val busy = Updater.progress >= 0 || updateState(Updater.status(this)) in setOf(Updater.State.DOWNLOADING, Updater.State.INSTALLING)
            showTab()
            if (busy) watchUpdate()
        }, 700)
    }

    /** A download or install that was interrupted long ago isn't still running. */
    private fun updateState(st: Updater.Status): Updater.State {
        val running = st.state == Updater.State.DOWNLOADING || st.state == Updater.State.INSTALLING
        return if (running && Updater.progress < 0 && System.currentTimeMillis() - st.checkedAt > 10 * 60 * 1000L) Updater.State.IDLE else st.state
    }

    private fun updateText(st: Updater.Status): String {
        val latest = st.latestName ?: "new"
        val pct = Updater.progress
        return when (updateState(st)) {
            Updater.State.IDLE -> "Updates install by themselves"
            Updater.State.UP_TO_DATE, Updater.State.NOT_PUBLISHED -> "You have the latest version"
            Updater.State.DOWNLOADING -> if (pct >= 0) "Downloading version $latest, $pct%" else "Downloading version $latest"
            Updater.State.INSTALLING -> "Installing version $latest. WellShare will close for a few seconds."
            Updater.State.NEEDS_TAP -> "Version $latest is ready"
            Updater.State.NEEDS_REINSTALL -> st.message ?: "Version $latest must be installed by hand once."
            Updater.State.FAILED -> "${st.message ?: "The update failed."} WellShare will try again later."
        }
    }

    private fun updateSection(): LinearLayout = ui.column().apply {
        val st = Updater.status(this@MainActivity)
        val fresh = st.updatedTo == BuildConfig.VERSION_NAME && System.currentTimeMillis() - st.updatedAt < 3 * 24 * 3600 * 1000L
        addView(ui.heading("Updates"))
        addView(ui.gap(4))
        addView(ui.body("Version ${BuildConfig.VERSION_NAME}"))
        addView(ui.small(updateText(st), if (st.state == Updater.State.FAILED || st.state == Updater.State.NEEDS_REINSTALL) ui.warn else ui.muted))
        if (Updater.progress >= 0) {
            addView(ui.gap(8))
            addView(ui.meter(Updater.progress / 100f))
        }
        if (fresh) addView(ui.small("Updated automatically on ${whenText(st.updatedAt)}"))
        else if (st.checkedAt > 0) addView(ui.small("Last checked ${whenText(st.checkedAt)}"))
        val notes = Updater.notes(this@MainActivity)
        if (notes != null && (fresh || st.state in setOf(Updater.State.DOWNLOADING, Updater.State.INSTALLING, Updater.State.NEEDS_TAP))) {
            addView(ui.gap(10))
            addView(ui.panel().apply { addView(ui.heading("What's new")); addView(ui.gap(4)); addView(ui.small(notes, ui.ink)) }, ui.fullWidth())
        }
        addView(ui.gap(12))
        if (!Updater.canInstall(this@MainActivity)) {
            addView(ui.banner("Automatic updates are off. Allow them once and you'll never need to download the app again.", "Allow automatic updates") { openInstallPermission() }, ui.fullWidth())
            addView(ui.gap(10))
        }
        when (updateState(st)) {
            Updater.State.NEEDS_TAP -> addView(ui.button("Install update") { installUpdate() }, ui.fullWidth())
            Updater.State.NEEDS_REINSTALL -> Updater.releasesPage?.let { page ->
                addView(ui.button("Open download page") {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) } catch (_: ActivityNotFoundException) {}
                }, ui.fullWidth())
            }
            Updater.State.DOWNLOADING, Updater.State.INSTALLING -> {}
            else -> {
                lateinit var check: View
                check = ui.button("Check for updates", primary = false) { check.isEnabled = false; checkForUpdate() }
                addView(check, ui.fullWidth())
            }
        }
    }

    private fun checkForUpdate() {
        Thread {
            Updater.check(this)
            redraw()
        }.start()
        watchUpdate()
    }

    private fun whenText(t: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))

    // ---------- The four tabs ----------

    private fun showTab(next: Int = tab) {
        val same = next == tab
        tab = next
        val col = ui.column()
        col.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(28))
        if (tab == 0) greeting(col)
        else {
            // On the other tabs SOS stays one tap away in the corner.
            col.addView(ui.row().apply {
                addView(ui.title(listOf("Home", "Activity", "Rules", "Settings")[tab]), ui.weight())
                addView(ui.sosButton("SOS", 44) { confirmSos() }, LinearLayout.LayoutParams(ui.dp(80), ui.dp(44)))
            }, ui.fullWidth())
            col.addView(ui.gap(14))
        }
        when (tab) { 0 -> homeTab(col); 1 -> activityTab(col); 2 -> rulesTab(col); else -> settingsTab(col) }
        setScreen(col, navBar(), keepScroll = same)
    }

    private fun navBar(): View = ui.row().apply {
        setBackgroundColor(ui.surface)
        setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4))
        val items = listOf("Home" to R.drawable.ic_home, "Activity" to R.drawable.ic_activity, "Rules" to R.drawable.ic_rules, "Settings" to R.drawable.ic_settings)
        items.forEachIndexed { i, (name, res) ->
            val on = i == tab
            addView(ui.column().apply {
                gravity = Gravity.CENTER
                minimumHeight = ui.dp(54)
                addView(ui.icon(res, if (on) ui.accent else ui.muted, 23))
                addView(ui.label(name, 12.5f, if (on) ui.accent else ui.muted, ui.medium).apply { gravity = Gravity.CENTER })
                isSelected = on
                contentDescription = name
                isClickable = true
                setOnClickListener { pickedDay = null; showTab(i) }
            }, ui.weight())
        }
    }

    @Deprecated("Activity API")
    override fun onBackPressed() {
        when {
            sosActive -> {} // leave the SOS screen with its own button
            prefs.isRegistered && prefs.safetyAsked && !onTab -> showTab()
            onTab && tab != 0 -> showTab(0)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    /** Usage totals, new rules, the hourly report and updates, without holding up the screen. */
    private fun loadInBackground() {
        Sync.schedule(this)
        Notify.showSharing(this)
        Thread {
            if (UsageCollector.hasUsageAccess(this)) try { days = UsageCollector.collect(this, 7) } catch (_: Exception) {}
            redraw()
            if (System.currentTimeMillis() - prefs.lastSyncAt > 15 * 60 * 1000L) Sync.run(this) else Sync.refreshRules(this)
            redraw()
            try { Updater.checkOnOpen(this) } catch (_: Exception) {}
            if (Updater.status(this).state != Updater.State.UP_TO_DATE) redraw()
        }.start()
    }

    /** Redraws the current tab from a background thread, unless the student is busy with something else. */
    private fun redraw() = main.post {
        if (sosActive || !visible) return@post
        if (!prefs.isRegistered) render() else if (onTab) showTab()
    }

    /** Adds a card with a heading and returns it. */
    private fun block(col: LinearLayout, title: String, detail: String? = null): LinearLayout = ui.card().also { b ->
        b.addView(ui.heading(title))
        if (detail != null) b.addView(ui.small(detail))
        b.addView(ui.gap(12))
        col.addView(b, ui.fullWidth())
        col.addView(ui.gap(12))
    }

    private fun banner(col: LinearLayout, text: String, action: String, onClick: () -> Unit) {
        col.addView(ui.banner(text, action, onClick), ui.fullWidth())
        col.addView(ui.gap(10))
    }

    private fun greeting(col: LinearLayout) {
        val hour = LocalDateTime.now().hour
        val hello = if (hour < 5) "Hello" else if (hour < 12) "Good morning" else if (hour < 17) "Good afternoon" else "Good evening"
        val first = prefs.fullName.orEmpty().trim().substringBefore(' ')
        col.addView(ui.title(if (first.isEmpty()) hello else "$hello, $first"))
        col.addView(ui.small(listOfNotNull(prefs.rollNo, prefs.groupName).joinToString(", ")))
        col.addView(ui.gap(6))
        val on = UsageCollector.hasUsageAccess(this)
        val sent = prefs.lastSyncAt
        val fresh = sent > 0 && System.currentTimeMillis() - sent < 12 * 3600 * 1000L
        col.addView(ui.row().apply {
            addView(ui.dot(if (on && fresh) ui.accent else ui.warn))
            addView(ui.small(when {
                !on -> "Not sharing: usage access is off"
                fresh -> "Sharing with your mentor"
                sent == 0L -> "Sharing starts with your first report"
                else -> "No report sent since ${whenText(sent)}"
            }))
        })
        col.addView(ui.gap(14))
    }

    private fun homeTab(col: LinearLayout) {
        val rules = RulesStore.active(this)
        val now = LocalDateTime.now()
        val today = days.lastOrNull()
        val used = today?.screenSec ?: 0L

        if (Updater.enabled && Updater.status(this).state == Updater.State.NEEDS_TAP)
            banner(col, "Version ${Updater.status(this).latestName ?: ""} of WellShare is ready.", "Install update") { showTab(3); installUpdate() }
        if (!prefs.controlsAccepted) banner(col, "Your mentor has new tools that aren't active on this phone yet.", "See what's new") { showNewControls() }
        if (!UsageCollector.hasUsageAccess(this)) banner(col, "Usage access is off, so your screen time isn't shared. Your mentor can see this.", "Turn on usage access") { openUsageSettings() }
        if (!Watcher.isEnabled(this)) banner(col, "Limits, quiet hours and website tracking are off. Your mentor can see this.", "Turn on in Accessibility") { openAccessibilitySettings() }

        // Hero: today, against the daily limit if there is one, otherwise against an average day
        val hero = ui.hero()
        val before = days.dropLast(1).map { it.screenSec }.filter { it > 0 }
        val usual = if (before.isEmpty()) 0L else before.sum() / before.size
        val limit = rules.dailyMinutes?.let { RulesMath.allowedToday(it, RulesStore.allowance(this), now.toLocalDate().toString()) }
        hero.addView(ui.small("Screen time today"))
        hero.addView(ui.big(if (today == null) "–" else Format.duration(used)))
        if (limit != null) {
            val left = limit - used
            hero.addView(ui.small(if (left > 0) "${Format.duration(left)} left of ${Format.duration(limit)}" else "Your ${Format.duration(limit)} for today are used up", if (left > 0) ui.muted else ui.error))
            hero.addView(ui.gap(12))
            hero.addView(ui.meter(used.toFloat() / limit, if (left <= 0) ui.error else if (left < limit / 5) ui.warn else ui.blue))
        } else if (usual > 0) {
            hero.addView(ui.small("An average day for you is ${Format.duration(usual)}"))
            hero.addView(ui.gap(12))
            hero.addView(ui.meter(used.toFloat() / usual))
        }
        hero.addView(ui.gap(16))
        hero.addView(ui.divider())
        hero.addView(ui.gap(12))
        hero.addView(figures((today?.unlocks?.toString() ?: "–") to "Unlocks", Format.duration(today?.nightSec ?: 0) to "After midnight", (if (usual > 0) Format.duration(usual) else "–") to "Average day"), ui.fullWidth())
        col.addView(hero, ui.fullWidth())
        col.addView(ui.gap(12))

        // SOS: always in the same place, big, and explained in one line
        val sos = ui.sosCard()
        sos.addView(ui.sosButton("SOS", 60) { confirmSos() }, ui.fullWidth())
        sos.addView(ui.gap(8))
        sos.addView(ui.small(if (prefs.sosPhone != null) "Emergency: calls your mentor (${prefs.sosPhone}) and sends your location."
            else "Emergency: alerts your mentor with your location. They haven't added a phone number yet."))
        col.addView(sos, ui.fullWidth())
        col.addView(ui.gap(12))

        if (rules.schedules.isNotEmpty()) {
            val active = RulesMath.current(rules, now)
            val next = RulesMath.upcoming(rules, now)
            val pass = active?.let { RulesStore.allowance(this).passUntil[it.id] } ?: 0L
            val text = when {
                active != null && pass > System.currentTimeMillis() -> "${active.name} is paused until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pass))}"
                active != null -> "${active.name} until ${Format.clock(active.end)}"
                next != null && next.second.toLocalDate() == now.toLocalDate() -> "${next.first.name} starts at ${Format.clock(next.first.start)}"
                else -> "No more quiet hours today"
            }
            block(col, "Quiet hours", text).addView(DayLine(this, ui, rules.schedules, now), ui.fullWidth())
        }

        // Timers, closest to running out first
        val day = now.toLocalDate().toString()
        val timers = rules.limits.sortedByDescending { l -> appUsed(l.pkg).toFloat() / RulesMath.allowedForApp(l, RulesStore.allowance(this), day) }
        if (timers.isNotEmpty()) {
            val b = block(col, "App timers", if (Watcher.isEnabled(this)) "Set by your mentor" else "Not working: turn on WellShare in Accessibility")
            timers.take(3).forEachIndexed { i, l -> if (i > 0) b.addView(ui.gap(14)); b.addView(timerRow(l), ui.fullWidth()) }
            if (timers.size > 3) b.addView(ui.link("All ${timers.size} timers") { showTab(2) }.apply { setPadding(0, ui.dp(14), 0, 0) })
        }

        if (days.isNotEmpty()) block(col, "This week", "Tap a day to see its apps and websites.").addView(weekChart(days.lastIndex), ui.fullWidth())
        bars(block(col, "Top apps today"), today?.apps?.take(3).orEmpty().map { Triple(it.pkg, it.name, it.sec) }, "No app use recorded yet today.")
        val sites = SitesStore(this).top(LocalDate.now(), 3)
        if (sites.isNotEmpty()) bars(block(col, "Top websites today"), sites.map { Triple(null, it.first, it.second) }, "")

        col.addView(ui.row().apply {
            addView(ui.icon(R.drawable.ic_sync, ui.muted, 16).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(8) })
            addView(ui.small(if (prefs.lastSyncAt == 0L) "Not sent yet" else "Last sent ${whenText(prefs.lastSyncAt)}"), ui.weight())
        }, ui.fullWidth())
    }

    /** Tapping a day opens it on the Activity tab. */
    private fun weekChart(chosen: Int): WeekChart {
        val shown = days
        return WeekChart(this, ui, shown, chosen) { i -> pickedDay = shown[i].day; showTab(1) }
    }

    /** A row of numbers with their names below. */
    private fun figures(vararg list: Pair<String, String>): LinearLayout = ui.row().apply {
        list.forEach { (value, name) ->
            addView(ui.column().apply { addView(ui.label(value, 17f, ui.ink, ui.semibold)); addView(ui.small(name)) }, ui.weight())
        }
    }

    private fun appUsed(pkg: String): Long = days.lastOrNull()?.apps?.firstOrNull { it.pkg == pkg }?.sec ?: 0L

    private fun timerRow(l: AppLimit, ask: Boolean = false): LinearLayout = ui.row().apply {
        val used = appUsed(l.pkg)
        val allowed = RulesMath.allowedForApp(l, RulesStore.allowance(this@MainActivity), LocalDate.now().toString())
        val left = allowed - used
        gravity = Gravity.TOP
        addView(ui.appIcon(l.pkg, l.name))
        addView(ui.column().apply {
            val r = ui.row()
            r.addView(ui.label(l.name, 15f, ui.ink, ui.medium).apply { maxLines = 1 }, ui.weight())
            r.addView(ui.small(if (left <= 0) "Used up" else "${Format.duration(left)} left", if (left <= 0) ui.error else ui.muted))
            addView(r, ui.fullWidth())
            addView(ui.gap(6))
            addView(ui.meter(used.toFloat() / allowed, if (left <= 0) ui.error else if (left < allowed / 5) ui.warn else ui.blue))
            addView(ui.gap(4))
            addView(ui.small("${Format.duration(used)} of ${Format.duration(allowed)}"))
            if (ask && left <= 0) addView(askLink("app", l.pkg, l.name))
        }, ui.weight())
    }

    /** "Ask for more time", or where the request stands. */
    private fun askLink(kind: String, target: String, name: String): View =
        if (RulesStore.pending(this, kind, target) != null) ui.small("Waiting for your mentor's answer").apply { setPadding(0, ui.dp(8), 0, 0) }
        else ui.link("Ask for more time") { showAsk(kind, target, name) }.apply { setPadding(0, ui.dp(10), ui.dp(10), ui.dp(4)) }

    private fun showAsk(kind: String, target: String, name: String) {
        val col = ui.column(24)
        col.addView(ui.title(if (kind == "daily") "More screen time today" else "More time for $name"))
        col.addView(ui.gap(8))
        col.addView(ui.body("Your mentor gets your request and answers it. Extra time only counts for today.").apply { setTextColor(ui.muted) })
        col.addView(ui.gap(22))
        col.addView(AskPanel(this, ui, kind, target, name) { toast("Sent. You'll get a notification when your mentor answers."); showTab() }.view, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("Cancel", primary = false) { showTab() }, ui.fullWidth())
        setScreen(col)
    }

    private fun activityTab(col: LinearLayout) {
        // The day tapped in the chart, otherwise today
        val chosen = days.indexOfFirst { it.day == pickedDay }.let { if (it >= 0) it else days.lastIndex }
        val day = days.getOrNull(chosen)
        val isToday = chosen == days.lastIndex
        val which = if (day == null || isToday) "today" else "on ${Format.date(day.day, short = true)}"
        if (day != null) {
            val b = ui.hero()
            b.addView(ui.heading("Last 7 days"))
            b.addView(ui.small("${Format.duration(days.sumOf { it.screenSec } / days.size)} a day on average. Tap a day to see it."))
            b.addView(ui.gap(10))
            b.addView(weekChart(chosen), ui.fullWidth())
            b.addView(ui.gap(14))
            b.addView(ui.divider())
            b.addView(ui.gap(12))
            b.addView(ui.heading(if (isToday) "Today" else Format.date(day.day)))
            b.addView(ui.gap(8))
            b.addView(figures(Format.duration(day.screenSec) to "Screen time", (day.unlocks?.toString() ?: "–") to "Unlocks", Format.duration(day.nightSec) to "After midnight"), ui.fullWidth())
            col.addView(b, ui.fullWidth())
            col.addView(ui.gap(12))
        }
        bars(block(col, "Apps $which"), day?.apps?.take(8).orEmpty().map { Triple(it.pkg, it.name, it.sec) },
            if (isToday) "No app use recorded yet today." else "No app use recorded on this day.")
        bars(block(col, "Websites $which", "Chrome and similar browsers, site names only"), SitesStore(this).top(day?.day ?: LocalDate.now(), 8).map { Triple(null, it.first, it.second) },
            if (!isToday) "No websites recorded on this day." else if (Watcher.isEnabled(this)) "No websites recorded yet today." else "Website tracking is off.")
        col.addView(ui.small("Your mentor sees the same numbers. They can differ a little from Digital Wellbeing, because each counts screen-on time slightly differently."))
    }

    /** Ranking bars. The first value is the app id, or null for websites. */
    private fun bars(into: LinearLayout, list: List<Triple<String?, String, Long>>, none: String) {
        if (list.isEmpty()) { into.addView(ui.small(none)); return }
        val max = list.first().third.coerceAtLeast(1)
        list.forEachIndexed { i, (pkg, name, sec) ->
            if (i > 0) into.addView(ui.gap(12))
            into.addView(ui.row().apply {
                if (pkg != null) addView(ui.appIcon(pkg, name, 30))
                addView(ui.column().apply {
                    addView(ui.row().apply {
                        addView(ui.body(name).apply { maxLines = 1 }, ui.weight())
                        addView(ui.small(Format.duration(sec)))
                    }, ui.fullWidth())
                    addView(ui.gap(4))
                    addView(ui.meter(sec.toFloat() / max))
                }, ui.weight())
            }, ui.fullWidth())
        }
    }

    private fun rulesTab(col: LinearLayout) {
        val rules = RulesStore.active(this)
        col.addView(ui.small("Set by your mentor. $alwaysWorks"))
        col.addView(ui.gap(14))
        if (rules.isEmpty) { block(col, "No rules yet", "When your mentor sets quiet hours, limits or blocks, they show up here."); return }

        rules.dailyMinutes?.let { m ->
            val used = days.lastOrNull()?.screenSec ?: 0L
            val allowed = RulesMath.allowedToday(m, RulesStore.allowance(this), LocalDate.now().toString())
            val b = block(col, "Daily screen time", "${Format.duration(used)} of ${Format.duration(allowed)} used today")
            b.addView(ui.meter(used.toFloat() / allowed, if (used >= allowed) ui.error else ui.blue))
            b.addView(askLink("daily", "", "screen time"))
        }
        if (rules.schedules.isNotEmpty()) {
            val b = block(col, "Quiet hours", "Only the apps listed open during these times.")
            val now = LocalDateTime.now()
            rules.schedules.forEachIndexed { i, s ->
                if (i > 0) b.addView(ui.divider())
                val allowed = s.allowed.values.filter { it.isNotBlank() }
                b.addView(ui.item(s.name, "${Format.days(s.days)}, ${Format.clock(s.start)} to ${Format.clock(s.end)}\n" +
                    if (allowed.isEmpty()) "No other apps" else "Open: ${allowed.joinToString()}",
                    right = if (RulesMath.isActive(s, now)) ui.label("On now", 14f, ui.accent, ui.medium) else null), ui.fullWidth())
                if (RulesMath.isActive(s, now)) b.addView(askLink("schedule", s.id, s.name))
            }
        }
        if (rules.limits.isNotEmpty()) {
            val b = block(col, "App timers", if (Watcher.isEnabled(this)) null else "Timers aren't working: turn on WellShare in Accessibility.")
            rules.limits.sortedBy { it.name.lowercase() }.forEachIndexed { i, l -> if (i > 0) b.addView(ui.gap(16)); b.addView(timerRow(l, ask = true), ui.fullWidth()) }
        }
        if (rules.blockedApps.isNotEmpty() || rules.blockedSites.isNotEmpty()) {
            val b = block(col, "Blocked", "These never open. If you need one, talk to your mentor.")
            rules.blockedApps.entries.sortedBy { it.value.lowercase() }.forEach { (pkg, name) -> b.addView(ui.item(name.ifBlank { pkg }, left = ui.appIcon(pkg, name.ifBlank { pkg })), ui.fullWidth()) }
            rules.blockedSites.sorted().forEach { b.addView(ui.item(it, left = ui.iconTile(R.drawable.ic_globe)), ui.fullWidth()) }
        }

        val today = LocalDate.now().toString()
        val asked = rules.requests.filter { it.day == today }
        if (asked.isNotEmpty()) {
            val b = block(col, "Your requests today")
            asked.forEachIndexed { i, r ->
                if (i > 0) b.addView(ui.divider())
                val (text, color) = when (r.status) {
                    "approved" -> "${Format.duration(r.granted * 60L)} approved" to ui.good
                    "declined" -> "Declined" to ui.muted
                    else -> "Waiting" to ui.warn
                }
                b.addView(ui.item(if (r.kind == "daily") "Screen time" else r.name, "Asked for ${Format.duration(r.minutes * 60L)}", right = ui.label(text, 14.5f, color, ui.medium)), ui.fullWidth())
            }
        }
    }

    private fun settingsTab(col: LinearLayout) {
        if (Updater.enabled) {
            col.addView(ui.card().apply { addView(updateSection(), ui.fullWidth()) }, ui.fullWidth())
            col.addView(ui.gap(12))
        }

        val share = block(col, "Sharing", syncText())
        lateinit var send: View
        send = ui.button("Send now", primary = false) { send.isEnabled = false; runSync { redraw() } }
        share.addView(send, ui.fullWidth())

        val perms = block(col, "Permissions", "WellShare needs these to work properly.")
        var first = true
        fun perm(icon: Int, name: String, why: String, on: Boolean, fix: () -> Unit) {
            if (!first) perms.addView(ui.divider())
            first = false
            perms.addView(ui.item(name, why, left = ui.iconTile(icon), right = ui.label(if (on) "On" else "Turn on", 14f, if (on) ui.good else ui.warn, ui.semibold), onClick = if (on) null else fix), ui.fullWidth())
        }
        perm(R.drawable.ic_activity, "Usage access", "Reads your screen time", UsageCollector.hasUsageAccess(this)) { openUsageSettings() }
        perm(R.drawable.ic_access, "Accessibility", "Limits, quiet hours, website names", Watcher.isEnabled(this)) { openAccessibilitySettings() }
        perm(R.drawable.ic_battery, "Background", "Reports and answers arrive on time", runsInBackground()) { askBackground() }
        perm(R.drawable.ic_bell, "Notifications", "Quick SOS button and answers", Notify.allowed(this)) {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY) else openAppInfo()
        }
        perm(R.drawable.ic_download, "Automatic updates", "New versions install by themselves", Updater.canInstall(this)) { openInstallPermission() }

        val look = block(col, "Appearance")
        val options = listOf("device" to "System", "light" to "Light", "dark" to "Dark")
        look.addView(ui.row().apply {
            options.forEachIndexed { i, (key, name) ->
                addView(ui.choice(name, prefs.appearance == key) { prefs.appearance = key; recreate() },
                    ui.weight().apply { if (i < options.lastIndex) marginEnd = ui.dp(8) })
            }
        }, ui.fullWidth())

        lockSection(col)

        val privacy = block(col, "Privacy")
        privacy.addView(ui.item("What your mentor sees", "And what is never collected", left = ui.iconTile(R.drawable.ic_lock), onClick = { showPrivacy() }), ui.fullWidth())
        if (SHOW_STOP_SHARING) {
            privacy.addView(ui.divider())
            privacy.addView(ui.item("Stop sharing on this phone", "Your mentor will see that you stopped", left = ui.iconTile(R.drawable.ic_leave, ui.error), onClick = { confirmStop() }), ui.fullWidth())
        }
        col.addView(ui.small(listOfNotNull(prefs.fullName, prefs.rollNo, prefs.groupName).joinToString(", ")))
    }

    private fun showPrivacy() {
        val col = ui.column(24)
        col.addView(ui.title("Your privacy"))
        col.addView(ui.gap(16))
        col.addView(section("What your mentor sees", mentorSees), ui.fullWidth())
        col.addView(section("What your mentor can do", mentorCan + alwaysWorks), ui.fullWidth())
        col.addView(section("Never collected", neverCollected), ui.fullWidth())
        col.addView(ui.body(HOW_TO_STOP))
        col.addView(ui.gap(18))
        col.addView(ui.button("Done", primary = false) { showTab() }, ui.fullWidth())
        setScreen(col)
    }

    private fun runSync(done: () -> Unit) {
        Thread {
            Sync.run(this)
            main.post {
                if (sosActive) return@post
                if (!prefs.isRegistered) render() else done()
            }
        }.start()
    }

    private fun syncText(): String {
        prefs.lastError?.let { return it }
        val t = prefs.lastSyncAt
        return if (t == 0L) "Not sent yet."
        else "Last sent ${whenText(t)}. WellShare sends a report about every hour by itself."
    }

    private fun confirmStop() {
        AlertDialog.Builder(this)
            .setTitle("Stop sharing?")
            .setMessage("This phone will stop sending reports, your mentor's rules will stop, and your mentor will see that you stopped. " +
                "They keep what was already sent. To join again later, register with the same roll number.")
            .setPositiveButton("Stop sharing") { _, _ ->
                val token = prefs.token
                val device = prefs.deviceHash
                Thread {
                    if (token != null && device != null) try { Api.reportStopped(token, device) } catch (_: Exception) {}
                    main.post {
                        Sync.cancel(this)
                        Notify.cancel(this)
                        SitesStore(this).clear()
                        prefs.clearRegistration()
                        UninstallLock.turnOff(this)
                        prefs.consented = false
                        prefs.controlsAccepted = false
                        days = emptyList()
                        tab = 0
                        prefs.safetyAsked = false
                        prefs.backgroundAsked = false
                        prefs.updatesAsked = false
                        prefs.lockAsked = false
                        render()
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- SOS ----------

    private fun confirmSos() {
        if (!prefs.isRegistered) return
        val who = prefs.sosPhone?.let { "calls your mentor ($it)" } ?: "alerts your mentor"
        AlertDialog.Builder(this)
            .setTitle("Send SOS?")
            .setMessage("This $who and sends them your location right now.")
            .setPositiveButton("Send SOS") { _, _ -> startSos() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startSos() {
        val token = prefs.token ?: return
        val device = prefs.deviceHash ?: return
        sosActive = true

        val col = ui.column(24)
        col.addView(ui.label("SOS", 34f, ui.sos, ui.semibold))
        col.addView(ui.gap(12))
        val alertLine = ui.body("Sending an alert to your mentor…")
        val locLine = ui.small(if (Sos.hasLocation(this)) "Getting your location…" else "Location not shared: WellShare isn't allowed to use location.")
        val seenLine = ui.body("")
        col.addView(alertLine); col.addView(ui.gap(8))
        col.addView(locLine); col.addView(ui.gap(8))
        col.addView(seenLine); col.addView(ui.gap(20))

        val callMentor: Button = ui.sosButton("Call mentor") { prefs.sosPhone?.let { placeCall(it) } }
        col.addView(callMentor, ui.fullWidth())
        col.addView(ui.gap(12))
        col.addView(ui.button("Call ${Sos.EMERGENCY_NUMBER} (emergency services)", primary = false) { placeCall(Sos.EMERGENCY_NUMBER) }, ui.fullWidth())
        col.addView(ui.gap(12))
        col.addView(ui.button("I'm safe now. Close", primary = false) {
            sosActive = false
            render()
        }, ui.fullWidth())
        setScreen(col)

        fun showNumber(n: String?) {
            callMentor.visibility = if (n != null) View.VISIBLE else View.GONE
            callMentor.text = if (n != null) "Call mentor ($n)" else "Call mentor"
        }
        val known = prefs.sosPhone
        showNumber(known)
        // Call straight away if we already know the number; the alert is sent in the background meanwhile.
        if (known != null) placeCall(known)

        Thread {
            val first = Sos.lastKnown(this)
            var sent: Pair<String, String?>? = null
            var error: Api.ApiError? = null
            for (attempt in 0 until 6) {
                try {
                    sent = Api.sendSos(token, device, first); error = null; break
                } catch (e: Api.ApiError) {
                    error = e
                    if (e.code != "NETWORK") break
                    Thread.sleep(5000)
                }
            }
            val result = sent
            if (result == null) {
                if (error?.code == "NETWORK") {
                    prefs.pendingSosAt = System.currentTimeMillis()
                    Sync.schedule(this)
                }
                main.post {
                    alertLine.setTextColor(ui.error)
                    alertLine.text = if (error?.code == "NETWORK")
                        "No internet, so the alert isn't sent yet. WellShare will keep trying for 30 minutes. Call your mentor or ${Sos.EMERGENCY_NUMBER} directly."
                    else error?.message ?: "The alert couldn't be sent."
                    locLine.text = ""
                }
                return@Thread
            }
            val (sosId, phone) = result
            if (phone != null) prefs.sosPhone = phone
            main.post {
                alertLine.text = "Alert sent to your mentor at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
                showNumber(phone ?: known)
                if (known == null && phone != null) placeCall(phone)
                if (phone == null && known == null) {
                    seenLine.text = "Your mentor hasn't added a phone number. If you're in danger, call ${Sos.EMERGENCY_NUMBER}."
                }
            }
            // A fresher location follows within ~20 seconds.
            Sos.fresh(this, 20_000) { fix ->
                val best = fix ?: first
                if (fix != null) try { Api.updateSosLocation(token, device, sosId, fix) } catch (_: Exception) {}
                main.post {
                    locLine.text = when {
                        best != null -> "Location shared (accurate to about ${best.accuracy.toInt()} m)."
                        Sos.hasLocation(this) -> "Couldn't find your location. Is location turned on?"
                        else -> "Location not shared: WellShare isn't allowed to use location."
                    }
                }
            }
            // Tell the student when a mentor has seen it (checks for 10 minutes).
            for (i in 0 until 40) {
                if (!sosActive) return@Thread
                try {
                    if (Api.sosSeen(token, device, sosId)) {
                        main.post { seenLine.setTextColor(ui.accent); seenLine.text = "Your mentor has seen your alert." }
                        return@Thread
                    }
                } catch (_: Exception) {}
                Thread.sleep(15_000)
            }
        }.start()
    }

    private fun placeCall(number: String) {
        try {
            startActivity(Sos.callIntent(this, number))
        } catch (_: SecurityException) {
            try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))) } catch (_: Exception) {}
        } catch (_: ActivityNotFoundException) {
            toast("This phone can't make calls. Number: $number")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

}
