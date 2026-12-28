package org.wellshare.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** Asks for the uninstall password, from WellShare's settings or over Android's page that switches the protection off. */
class UnlockActivity : Activity() {
    companion object {
        private const val EXTRA_GUARD = "guard"

        /** guard = shown over Android's page, so leaving goes to the home screen and not back to that page. */
        fun intent(c: Context, guard: Boolean): Intent = Intent(c, UnlockActivity::class.java).putExtra(EXTRA_GUARD, guard)
    }

    private val guard get() = intent.getBooleanExtra(EXTRA_GUARD, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Ui.theme(this))
        super.onCreate(savedInstanceState)
        if (!UninstallLock.isOn(this)) { finish(); return }
        val ui = Ui(this)
        val col = ui.column(24)
        col.addView(ui.title("Enter your uninstall password"))
        col.addView(ui.gap(10))
        col.addView(ui.body("You chose this password in WellShare. After you enter it, WellShare can be uninstalled.").apply { setTextColor(ui.muted) })
        col.addView(ui.gap(22))
        val input = ui.passwordInput("Password")
        col.addView(input, ui.fullWidth())
        val status = ui.small("", ui.error)
        col.addView(status)
        col.addView(ui.gap(12))
        lateinit var go: View
        go = ui.button("Turn protection off") {
            go.isEnabled = false
            status.text = ""
            val typed = input.text.toString()
            Thread {
                val error = UninstallLock.tryPassword(this, typed)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (error == null) unlocked() else { go.isEnabled = true; input.text.clear(); status.text = error }
                }
            }.start()
        }
        col.addView(go, ui.fullWidth())
        col.addView(ui.gap(10))
        col.addView(ui.button("Cancel", primary = false) { leave() }, ui.fullWidth())
        col.addView(ui.gap(18))
        col.addView(ui.small("Forgot it? Ask your mentor to reset your phone link. That also deletes your reports."))

        setContentView(ScrollView(this).apply {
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
        })
    }

    private fun unlocked() {
        UninstallLock.turnOff(this)
        Toast.makeText(this, "Protection is off. WellShare can be uninstalled now.", Toast.LENGTH_LONG).show()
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
