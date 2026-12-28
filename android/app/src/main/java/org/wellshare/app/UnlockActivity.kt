package org.wellshare.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

/**
 * Asks for the uninstall password, from WellShare's settings or over Android's page that switches it off.
 * If the student is stuck, their mentor can help: tell them the password, or turn it off from the dashboard.
 */
class UnlockActivity : Activity() {
    companion object {
        private const val EXTRA_GUARD = "guard"
        private const val POLL_MS = 15_000L

        /** True while this screen is showing (the mentor's help then appears here instead of as a notification). */
        @Volatile var visible = false

        /** guard = shown over Android's page, so leaving goes to the home screen and not back to that page. */
        fun intent(c: Context, guard: Boolean): Intent = Intent(c, UnlockActivity::class.java).putExtra(EXTRA_GUARD, guard)
    }

    private val guard get() = intent.getBooleanExtra(EXTRA_GUARD, false)
    private lateinit var ui: Ui
    private val main = Handler(Looper.getMainLooper())
    private var message = ""
    private var done = false

    /** While the student waits for help: has the mentor turned it off? */
    private val poll = object : Runnable {
        override fun run() {
            if (!visible) return
            Thread {
                UninstallLock.report(applicationContext)
                Sync.refreshRules(applicationContext)
                main.post { if (visible && !UninstallLock.isOn(this@UnlockActivity)) finished("Your mentor turned it off for you.") }
            }.start()
            main.postDelayed(this, POLL_MS)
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
        message = ""
    }

    override fun onResume() {
        super.onResume()
        if (!UninstallLock.isOn(this)) { finish(); return }
        visible = true
        render()
        startPolling()
    }

    override fun onPause() {
        visible = false
        main.removeCallbacks(poll)
        super.onPause()
    }

    private fun startPolling() {
        main.removeCallbacks(poll)
        if (UninstallLock.wantsHelp(this) || UninstallLock.pauseLeft(this) > 0) main.postDelayed(poll, 2_000)
    }

    private fun render() {
        val pause = UninstallLock.pauseLeft(this)
        val col = ui.column(24)
        if (pause > 0) {
            val at = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(System.currentTimeMillis() + pause))
            col.addView(ui.title("Let's take a break"))
            col.addView(ui.gap(10))
            col.addView(ui.body("That was ${LockMath.TRIES} tries. You can try again after $at. Your mentor can help you before that.").apply { setTextColor(ui.muted) })
        } else {
            col.addView(ui.title("Enter your uninstall password"))
            col.addView(ui.gap(10))
            col.addView(ui.body("You set this to give yourself a moment before removing WellShare. Still sure? Type it, and WellShare can be uninstalled.").apply { setTextColor(ui.muted) })
            col.addView(ui.gap(22))
            val input = ui.passwordInput("Password")
            col.addView(input, ui.fullWidth())
            if (message.isNotEmpty()) { col.addView(ui.gap(6)); col.addView(ui.small(message, ui.warn)) }
            col.addView(ui.gap(12))
            lateinit var go: View
            go = ui.button("Continue") {
                val typed = input.text.toString().trim()
                if (typed.isEmpty()) return@button
                go.isEnabled = false
                Thread {
                    val right = UninstallLock.tryPassword(applicationContext, typed)
                    main.post {
                        if (isFinishing || isDestroyed) return@post
                        if (right) { UninstallLock.turnOff(this); finished("WellShare can be uninstalled now."); return@post }
                        val left = UninstallLock.triesLeft(this)
                        message = "That isn't it. ${if (left == 1) "1 try" else "$left tries"} left before a 24-hour break."
                        render()
                        startPolling()
                    }
                    if (!right) UninstallLock.report(applicationContext)
                }.start()
            }
            col.addView(go, ui.fullWidth())
        }

        col.addView(ui.gap(24))
        if (UninstallLock.wantsHelp(this)) {
            col.addView(ui.panel().apply {
                addView(ui.heading("Your mentor has been asked"))
                addView(ui.small("They can tell you the password, or turn it off from their side. This screen updates by itself, and you'll get a notification."))
            }, ui.fullWidth())
        } else {
            col.addView(ui.panel().apply {
                addView(ui.heading("Forgot it?"))
                addView(ui.small("That's fine. Your mentor can tell you the password, or turn it off for you."))
                addView(ui.gap(12))
                addView(ui.button("Ask my mentor for help", primary = pause > 0) {
                    UninstallLock.askForHelp(this@UnlockActivity)
                    render()
                    startPolling()
                }, ui.fullWidth())
            }, ui.fullWidth())
        }
        col.addView(ui.gap(12))
        col.addView(ui.button("Keep WellShare", primary = false) { leave() }, ui.fullWidth())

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

    private fun finished(text: String) {
        if (done) return
        done = true
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        if (guard) try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
        finish()
    }

    private fun leave() {
        if (guard) startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Deprecated("Activity API")
    override fun onBackPressed() = leave()
}
