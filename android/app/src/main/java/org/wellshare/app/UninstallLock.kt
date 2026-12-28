package org.wellshare.app

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Optional help for the student: a password that gives them a moment to think before WellShare is removed.
 * The mentor can see it (the student is told so before choosing it), hears about wrong tries, and can turn it off.
 *
 * Android refuses to uninstall an app while it is a "device admin app", so WellShare becomes one, with no
 * powers over the phone (see res/xml/device_admin.xml). Watcher asks for the password on the Android page
 * that switches this off. It makes removing WellShare a deliberate step; it can't make it impossible:
 * with Accessibility off, nothing asks for the password.
 */
object UninstallLock {
    private const val HELP_MS = 24 * 60 * 60 * 1000L

    private fun admin(c: Context) = ComponentName(c, LockReceiver::class.java)
    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)

    fun isOn(c: Context): Boolean = Prefs(c).lockHash != null && dpm(c)?.isAdminActive(admin(c)) == true

    /** Android's own page where the student confirms it. */
    fun activateIntent(c: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(c))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "This lets WellShare ask for your password before it is uninstalled. WellShare can't lock, erase or change anything else on your phone with it.")

    /** Keeps a new password: as a hash to check against, and encrypted until it has reached the mentor's dashboard. Background thread. */
    fun choose(c: Context, password: String) {
        val p = Prefs(c)
        p.lockTries = 0
        p.lockHelpAt = 0L
        p.lockEvents = null
        p.lockToSend = password
        p.lockHash = LockMath.hash(password)
    }

    // ---------- trying the password ----------

    /** What is left of the 24-hour pause, in ms. 0 = the student can try. */
    fun pauseLeft(c: Context): Long {
        val p = Prefs(c)
        return LockMath.pauseLeft(p.lockTries, LockMath.since(p.lockTryClock, p.lockTryUptime, p.lockTryBoot,
            System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot(c)))
    }

    /** True if the password is right. A wrong one is counted, and the mentor hears about it. Slow on purpose: background thread. */
    fun tryPassword(c: Context, password: String): Boolean {
        val p = Prefs(c)
        val stored = p.lockHash ?: return true
        if (pauseLeft(c) > 0) return false
        if (p.lockTries >= LockMath.TRIES) p.lockTries = 0 // the pause is over: three new tries
        if (LockMath.matches(password, stored)) { p.lockTries = 0; return true }
        p.lockTryClock = System.currentTimeMillis()
        p.lockTryUptime = SystemClock.elapsedRealtime()
        p.lockTryBoot = boot(c)
        p.lockTries = p.lockTries + 1
        note(c, "wrong")
        return false
    }

    fun triesLeft(c: Context): Int = (LockMath.TRIES - Prefs(c).lockTries).coerceAtLeast(0)

    private fun boot(c: Context): Int = try { Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0) } catch (_: Exception) { 0 }

    // ---------- help from the mentor ----------

    fun askForHelp(c: Context) {
        Prefs(c).lockHelpAt = System.currentTimeMillis()
        note(c, "help")
    }

    /** The student asked for help in the last day: look for the mentor's answer more often. */
    fun wantsHelp(c: Context): Boolean = System.currentTimeMillis() - Prefs(c).lockHelpAt in 0 until HELP_MS && isOn(c)

    /** Only the kind and the time. What was typed is never kept or sent. */
    private fun note(c: Context, kind: String) {
        val p = Prefs(c)
        synchronized(this) {
            val list = p.lockEvents.orEmpty().split(',').filter { it.isNotBlank() } + "$kind@${System.currentTimeMillis()}"
            p.lockEvents = list.takeLast(20).joinToString(",")
        }
    }

    /** Sends a new password and what happened since. Whatever can't be sent now goes with the next sync. Background thread. */
    fun report(c: Context) {
        val p = Prefs(c)
        val token = p.token ?: return
        val device = p.deviceHash ?: return
        synchronized(this) {
            try {
                p.lockToSend?.let { Api.setLock(token, device, it); p.lockToSend = null }
                val events = p.lockEvents.orEmpty().split(',').filter { '@' in it }
                if (events.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    val list = JSONArray()
                    events.forEach { e ->
                        val (kind, at) = e.split('@')
                        list.put(JSONObject().put("kind", kind).put("ago_sec", ((now - at.toLong()) / 1000).coerceAtLeast(0L)))
                    }
                    Api.lockEvents(token, device, list)
                    p.lockEvents = null
                }
            } catch (_: Exception) {} // no internet, or the database isn't upgraded yet
        }
    }

    // ---------- turning it off ----------

    /** Lets WellShare be uninstalled again. */
    fun turnOff(c: Context) {
        forget(c)
        try { dpm(c)?.removeActiveAdmin(admin(c)) } catch (_: Exception) {}
        // Tell the dashboard, so the password is deleted there too (the hourly report does the same).
        val app = c.applicationContext
        Thread { try { Sync.run(app) } catch (_: Exception) {} }.start()
    }

    fun forget(c: Context) {
        val p = Prefs(c)
        p.lockHash = null
        p.lockToSend = null
        p.lockTries = 0
        p.lockHelpAt = 0L
    }

    /** The mentor turned it off from the dashboard. */
    fun released(c: Context) {
        if (!isOn(c)) return
        turnOff(c)
        if (!UnlockActivity.visible) Notify.post(c, 8, "Uninstall password turned off", "Your mentor turned it off for you.")
    }
}

/** Android needs this to treat WellShare as a device admin app. Only the system can call it. */
class LockReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "You set an uninstall password for WellShare. To turn it off, open WellShare, then Settings, then Uninstall password."

    /** Switched off on Android's page: forget the password, so WellShare doesn't claim to be using one. */
    override fun onDisabled(context: Context, intent: Intent) = UninstallLock.forget(context)
}
