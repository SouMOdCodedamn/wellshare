package org.wellshare.app

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Optional: WellShare can't be uninstalled until the student types a password they chose themselves.
 *
 * Android refuses to uninstall an app while it is a "device admin app", so WellShare becomes one, with no
 * powers over the phone (see res/xml/device_admin.xml). Watcher asks for the password on the Android page
 * that switches this off. It makes removing WellShare a deliberate step; it can't make it impossible:
 * with Accessibility off, nothing asks for the password.
 */
object UninstallLock {
    private fun admin(c: Context) = ComponentName(c, LockReceiver::class.java)
    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)

    fun isOn(c: Context): Boolean = Prefs(c).lockHash != null && dpm(c)?.isAdminActive(admin(c)) == true

    /** Android's own page where the student confirms it. */
    fun activateIntent(c: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(c))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "This stops WellShare from being uninstalled without your password. WellShare can't lock, erase or change anything else on your phone with it.")

    /** Checks the password. Returns null if it is right, otherwise what to tell the student. Slow on purpose: background thread. */
    fun tryPassword(c: Context, password: String): String? {
        val p = Prefs(c)
        val stored = p.lockHash ?: return null
        val now = System.currentTimeMillis()
        val wait = LockMath.waitLeft(p.lockTries, p.lockLastTryAt, now)
        if (wait > 0) return "Too many wrong tries. Try again in ${(wait + 999) / 1000} seconds."
        if (LockMath.matches(password, stored)) { p.lockTries = 0; return null }
        p.lockTries = p.lockTries + 1
        p.lockLastTryAt = now
        return "That password isn't right."
    }

    /** Lets WellShare be uninstalled again. Also used when the mentor resets the phone link. */
    fun turnOff(c: Context) {
        val p = Prefs(c)
        p.lockHash = null
        p.lockTries = 0
        try { dpm(c)?.removeActiveAdmin(admin(c)) } catch (_: Exception) {}
    }
}

/** Android needs this to treat WellShare as a device admin app. Only the system can call it. */
class LockReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "WellShare is protected by your uninstall password. To remove it, open WellShare, then Settings, then Uninstall password."

    /** Switched off on Android's page: forget the password, so WellShare doesn't claim to be protected. */
    override fun onDisabled(context: Context, intent: Intent) {
        Prefs(context).lockHash = null
    }
}
