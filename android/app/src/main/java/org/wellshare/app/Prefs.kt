package org.wellshare.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Small key-value store kept only on this phone (never backed up). */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("wellshare", Context.MODE_PRIVATE)

    var consented: Boolean
        get() = sp.getBoolean("consented", false)
        set(v) = sp.edit().putBoolean("consented", v).apply()

    /** Secret upload token: stored encrypted with a key kept in the Android Keystore. */
    var token: String?
        get() = readSecret("token")
        set(v) = writeSecret("token", v)

    /** Hashed device id: stored encrypted too. */
    var deviceHash: String?
        get() = readSecret("device_hash")
        set(v) = writeSecret("device_hash", v)

    private fun readSecret(key: String): String? {
        val raw = sp.getString(key, null) ?: return null
        val plain = Secure.decrypt(raw)
        // Values saved by older versions were plain text: encrypt them now.
        if (plain != null && !raw.startsWith(Secure.PREFIX)) writeSecret(key, plain)
        return plain
    }

    private fun writeSecret(key: String, v: String?) {
        if (v == null) sp.edit().remove(key).apply()
        else sp.edit().putString(key, Secure.encrypt(v)).apply()
    }

    var fullName: String?
        get() = sp.getString("full_name", null)
        set(v) = sp.edit().putString("full_name", v).apply()

    var rollNo: String?
        get() = sp.getString("roll_no", null)
        set(v) = sp.edit().putString("roll_no", v).apply()

    var groupName: String?
        get() = sp.getString("group_name", null)
        set(v) = sp.edit().putString("group_name", v).apply()

    var lastSyncAt: Long
        get() = sp.getLong("last_sync_at", 0L)
        set(v) = sp.edit().putLong("last_sync_at", v).apply()

    var lastSyncAttemptAt: Long
        get() = sp.getLong("last_sync_attempt_at", 0L)
        set(v) = sp.edit().putLong("last_sync_attempt_at", v).apply()

    /** The student has seen the "run in the background" request. */
    var backgroundAsked: Boolean
        get() = sp.getBoolean("background_asked", false)
        set(v) = sp.edit().putBoolean("background_asked", v).apply()

    var lastError: String?
        get() = sp.getString("last_error", null)
        set(v) = sp.edit().putString("last_error", v).apply()

    /** Number the SOS button calls (set by the mentor on the dashboard). */
    var sosPhone: String?
        get() = sp.getString("sos_phone", null)
        set(v) = sp.edit().putString("sos_phone", v).apply()

    /** Quiet hours, blocks, limits and requests as the server sent them (see RulesStore). */
    var rulesJson: String?
        get() = sp.getString("rules", null)
        set(v) = sp.edit().putString("rules", v).apply()

    var allowanceJson: String?
        get() = sp.getString("allowance", null)
        set(v) = sp.edit().putString("allowance", v).apply()

    var lastRulesAt: Long
        get() = sp.getLong("last_rules_at", 0L)
        set(v) = sp.edit().putLong("last_rules_at", v).apply()

    /** The student agreed to quiet hours, blocking and daily limits (new in version 1.0). */
    var controlsAccepted: Boolean
        get() = sp.getBoolean("controls_accepted", false)
        set(v) = sp.edit().putBoolean("controls_accepted", v).apply()

    /** light, dark or device. */
    var appearance: String
        get() = sp.getString("appearance", "device") ?: "device"
        set(v) = sp.edit().putString("appearance", v).apply()

    /** The student has seen the "SOS and notifications" setup step. */
    var safetyAsked: Boolean
        get() = sp.getBoolean("safety_asked", false)
        set(v) = sp.edit().putBoolean("safety_asked", v).apply()

    /** The student has seen the "get updates automatically" setup step. */
    var updatesAsked: Boolean
        get() = sp.getBoolean("updates_asked", false)
        set(v) = sp.edit().putBoolean("updates_asked", v).apply()

    /** Salted hash of the uninstall password (see LockMath); null = none set. */
    var lockHash: String?
        get() = readSecret("lock_hash")
        set(v) = writeSecret("lock_hash", v)

    /** The password itself, encrypted, only until it has reached the mentor's dashboard. */
    var lockToSend: String?
        get() = readSecret("lock_to_send")
        set(v) = writeSecret("lock_to_send", v)

    var lockTries: Int
        get() = sp.getInt("lock_tries", 0)
        set(v) = sp.edit().putInt("lock_tries", v).apply()

    /** When the last wrong try was: by the clock, by the phone's uptime, and during which start of the phone. */
    var lockTryClock: Long
        get() = sp.getLong("lock_try_clock", 0L)
        set(v) = sp.edit().putLong("lock_try_clock", v).apply()
    var lockTryUptime: Long
        get() = sp.getLong("lock_try_uptime", 0L)
        set(v) = sp.edit().putLong("lock_try_uptime", v).apply()
    var lockTryBoot: Int
        get() = sp.getInt("lock_try_boot", 0)
        set(v) = sp.edit().putInt("lock_try_boot", v).apply()

    var lockHelpAt: Long
        get() = sp.getLong("lock_help_at", 0L)
        set(v) = sp.edit().putLong("lock_help_at", v).apply()

    /** Wrong tries and requests for help that still have to be sent, as "wrong@time,help@time". */
    var lockEvents: String?
        get() = sp.getString("lock_events", null)
        set(v) = sp.edit().putString("lock_events", v).apply()

    /** The student has seen the "uninstall password" setup step. */
    var lockAsked: Boolean
        get() = sp.getBoolean("lock_asked", false)
        set(v) = sp.edit().putBoolean("lock_asked", v).apply()

    /** An SOS that could not be sent yet (no internet); sent with the next sync. */
    var pendingSosAt: Long
        get() = sp.getLong("pending_sos_at", 0L)
        set(v) = sp.edit().putLong("pending_sos_at", v).apply()

    var limits: List<AppLimit>
        get() = try {
            val a = JSONArray(sp.getString("limits", "[]") ?: "[]")
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val pkg = o.optString("pkg")
                val min = o.optInt("minutes", 0)
                if (pkg.isBlank() || min <= 0) null else AppLimit(pkg, o.optString("name").ifBlank { pkg }, min)
            }
        } catch (_: Exception) {
            emptyList()
        }
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("pkg", it.pkg).put("name", it.name).put("minutes", it.minutes)) }
            sp.edit().putString("limits", a.toString()).apply()
        }

    val isRegistered: Boolean get() = !token.isNullOrBlank() && !deviceHash.isNullOrBlank()

    fun clearRegistration() {
        sp.edit()
            .remove("token").remove("full_name").remove("roll_no")
            .remove("group_name").remove("last_sync_at").remove("last_error")
            .remove("limits").remove("sos_phone").remove("pending_sos_at")
            .remove("rules").remove("allowance").remove("last_rules_at")
            .apply()
    }
}
