package org.wellshare.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Shown over an app or website that is blocked, out of time, or outside quiet hours.
 * Says why and until when, and lets the student ask for more time. Leaving always goes to the home screen.
 */
class BlockActivity : Activity() {

    companion object {
        private const val EXTRA_REASON = "reason"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_TARGET = "target"
        private const val EXTRA_MINUTES = "minutes"
        private const val EXTRA_UNTIL = "until"
        private const val EXTRA_PKG = "pkg"

        /** True while this screen is showing (answers then appear here instead of as a notification). */
        @Volatile var visible = false

        fun intent(c: Context, d: Decision, pkg: String): Intent = Intent(c, BlockActivity::class.java)
            .putExtra(EXTRA_REASON, (d.reason ?: Reason.APP_TIMER).name)
            .putExtra(EXTRA_NAME, d.name).putExtra(EXTRA_TARGET, d.target)
            .putExtra(EXTRA_MINUTES, d.minutes).putExtra(EXTRA_UNTIL, d.until).putExtra(EXTRA_PKG, pkg)
    }

    private lateinit var ui: Ui
    private val main = Handler(Looper.getMainLooper())
    private var askedId: String? = null

    private val poll = object : Runnable {
        override fun run() {
            if (!visible) return
            Thread {
                Sync.refreshRules(applicationContext)
                main.post { if (visible && askedId != null) render() }
            }.start()
            main.postDelayed(this, 15_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Ui.theme(this))
        super.onCreate(savedInstanceState)
        ui = Ui(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        askedId = null
    }

    override fun onResume() {
        super.onResume()
        visible = true
        render()
        if (askedId != null) main.postDelayed(poll, 5_000)
    }

    override fun onPause() {
        visible = false
        main.removeCallbacks(poll)
        super.onPause()
    }

    private fun render() {
        val reason = try { Reason.valueOf(intent.getStringExtra(EXTRA_REASON) ?: "") } catch (_: Exception) { Reason.APP_TIMER }
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val target = intent.getStringExtra(EXTRA_TARGET).orEmpty()
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
        val until = intent.getIntExtra(EXTRA_UNTIL, 0)
        val pkg = intent.getStringExtra(EXTRA_PKG).orEmpty()
        val app = UsageCollector.label(this, pkg)
        val always = "Phone calls, SMS, alarms and SOS always work."

        val (title, text) = when (reason) {
            Reason.QUIET_HOURS -> {
                val allowed = RulesStore.all(this).schedules.firstOrNull { it.id == target }?.allowed?.values?.filter { it.isNotBlank() }.orEmpty()
                "$name until ${Format.clock(until)}" to
                    (if (allowed.isEmpty()) "$app is closed until then. $always" else "$app is closed until then. You can still use ${allowed.joinToString()}. $always")
            }
            Reason.APP_TIMER -> "$name is done for today" to "Your mentor set ${Format.duration(minutes * 60L)} a day. It opens again after midnight."
            Reason.DAILY_LIMIT -> "Screen time is up for today" to "Your mentor set ${Format.duration(minutes * 60L)} a day for the whole phone. Apps open again after midnight. $always"
            Reason.BLOCKED_APP -> "$name is blocked" to "Your mentor blocked this app. If you need it, talk to them."
            Reason.BLOCKED_SITE -> "$name is blocked" to "Your mentor blocked this website. If you need it, talk to them."
        }

        val col = ui.column(24)
        col.gravity = Gravity.CENTER_VERTICAL
        col.addView(ui.title(title))
        col.addView(ui.gap(10))
        col.addView(ui.body(text).apply { setTextColor(ui.muted) })
        col.addView(ui.gap(26))

        val kind = when (reason) { Reason.APP_TIMER -> "app"; Reason.DAILY_LIMIT -> "daily"; Reason.QUIET_HOURS -> "schedule"; else -> null }
        if (kind != null) {
            val pending = RulesStore.pending(this, kind, target)
            if (pending != null) askedId = pending.id
            val answer = askedId?.let { id -> RulesStore.all(this).requests.firstOrNull { it.id == id } }
            when {
                pending != null -> {
                    col.addView(ui.panel().apply {
                        addView(ui.heading("Waiting for your mentor"))
                        addView(ui.small("You asked for ${Format.duration(pending.minutes * 60L)}. You can close this screen; you'll get a notification."))
                    }, ui.fullWidth())
                    main.removeCallbacks(poll)
                    main.postDelayed(poll, 15_000)
                }
                answer?.status == "approved" -> {
                    col.addView(ui.panel().apply {
                        addView(ui.label("Approved: ${Format.duration(answer.granted * 60L)} more", 17f, ui.good, ui.semibold))
                    }, ui.fullWidth())
                    col.addView(ui.gap(12))
                    col.addView(ui.button("Open $app") { reopen(pkg) }, ui.fullWidth())
                }
                answer?.status == "declined" -> col.addView(ui.panel().apply {
                    addView(ui.heading("Your mentor said no this time"))
                    addView(ui.small("Talk to them if it's important."))
                }, ui.fullWidth())
                Prefs(this).controlsAccepted -> col.addView(AskPanel(this, ui, kind, target, name) { render() }.view, ui.fullWidth())
            }
            col.addView(ui.gap(12))
        }
        if (reason == Reason.BLOCKED_SITE) {
            col.addView(ui.button("Back to the browser") { openBlankTab(pkg) }, ui.fullWidth())
            col.addView(ui.gap(12))
        }
        col.addView(ui.button("Go to home screen", primary = false) { goHome() }, ui.fullWidth())

        val scroll = ScrollView(this).apply {
            setBackgroundColor(ui.bg)
            isFillViewport = true
            addView(col, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(scroll)
        scroll.requestApplyInsets()
    }

    private fun reopen(pkg: String) {
        val i = packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) { goHome(); return }
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /** Opens a new tab, because the browser would otherwise come back on the blocked page. */
    private fun openBlankTab(pkg: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/")).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        } catch (_: Exception) {
            goHome()
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Deprecated("Back always leads home, never back into the blocked app")
    override fun onBackPressed() {
        goHome()
    }
}
