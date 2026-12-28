package org.wellshare.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Keeps the mentor's rules on the phone, so they also work without internet. */
object RulesStore {
    /** Tells the mentor's dashboard that this phone enforces quiet hours, blocks and daily limits. */
    const val FEATURES = 3

    @Volatile private var cachedRaw: String? = null
    @Volatile private var cached: Rules = Rules()

    /** Everything the mentor set, whether or not the student has agreed to the new controls yet. */
    fun all(c: Context): Rules {
        val prefs = Prefs(c)
        val raw = prefs.rulesJson ?: return Rules(limits = prefs.limits)
        if (raw != cachedRaw) {
            cached = try { parse(JSONObject(raw)) } catch (_: Exception) { Rules(limits = prefs.limits) }
            cachedRaw = raw
        }
        return cached
    }

    /** What WellShare enforces: only app timers until the student has agreed to the new controls. */
    fun active(c: Context): Rules {
        val r = all(c)
        return if (Prefs(c).controlsAccepted) r else Rules(limits = r.limits)
    }

    fun hasPending(c: Context): Boolean {
        val today = LocalDate.now().toString()
        return all(c).requests.any { it.status == "pending" && it.day == today }
    }

    fun pending(c: Context, kind: String, target: String): TimeRequest? {
        val today = LocalDate.now().toString()
        return all(c).requests.firstOrNull { it.kind == kind && it.day == today && it.status == "pending" && (kind == "daily" || it.target == target) }
    }

    /** Saves new rules from the server and works out newly approved extra time. Background thread. */
    @Synchronized
    fun save(c: Context, o: JSONObject?) {
        o ?: return // the database hasn't been upgraded yet
        val prefs = Prefs(c)
        val before = all(c).requests.associate { it.id to it.status }
        prefs.rulesJson = o.toString()
        prefs.lastRulesAt = System.currentTimeMillis()
        if (o.optBoolean("release_lock")) UninstallLock.released(c)
        val rules = all(c)
        prefs.limits = rules.limits
        prefs.allowanceJson = write(RulesMath.applyApproved(
            allowance(c), rules, LocalDate.now().toString(), System.currentTimeMillis(),
            usedApp = { pkg -> try { UsageCollector.todaySeconds(c, pkg) } catch (_: Exception) { 0L } },
            usedTotal = { try { UsageCollector.today(c)?.screenSec ?: 0L } catch (_: Exception) { 0L } },
        )).toString()
        // Tell the student about an answer, unless they are looking at WellShare already.
        rules.requests.firstOrNull { it.status != "pending" && before[it.id] == "pending" }?.let {
            if (!MainActivity.visible && !BlockActivity.visible) Notify.answer(c, it)
        }
    }

    fun allowance(c: Context): Allowance {
        val o = try { JSONObject(Prefs(c).allowanceJson ?: return Allowance()) } catch (_: Exception) { return Allowance() }
        fun map(key: String): Map<String, Long> =
            o.optJSONObject(key)?.let { m -> m.keys().asSequence().associateWith { m.optLong(it) } } ?: emptyMap()
        val seen = o.optJSONArray("seen")
        return Allowance(o.optString("day"), map("apps"), o.optLong("total"), map("pass"),
            if (seen == null) emptySet() else (0 until seen.length()).map { seen.optString(it) }.toSet())
    }

    private fun write(a: Allowance): JSONObject = JSONObject()
        .put("day", a.day).put("total", a.total)
        .put("apps", JSONObject().also { m -> a.apps.forEach { (k, v) -> m.put(k, v) } })
        .put("pass", JSONObject().also { m -> a.passUntil.forEach { (k, v) -> m.put(k, v) } })
        .put("seen", JSONArray().also { s -> a.seen.forEach { s.put(it) } })

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    fun parseLimits(a: JSONArray?): List<AppLimit> = a.objects().mapNotNull { o ->
        val pkg = o.optString("pkg")
        val min = o.optInt("minutes", 0)
        if (pkg.isBlank() || min <= 0) null else AppLimit(pkg, o.optString("name").ifBlank { pkg }, min)
    }

    private fun parse(o: JSONObject): Rules {
        val sites = o.optJSONArray("blocked_sites")
        return Rules(
            limits = parseLimits(o.optJSONArray("limits")),
            blockedApps = o.optJSONArray("blocked_apps").objects().associate { it.optString("pkg") to it.optString("name") },
            blockedSites = if (sites == null) emptySet() else (0 until sites.length()).map { sites.optString(it) }.filter { it.isNotBlank() }.toSet(),
            schedules = o.optJSONArray("schedules").objects().map { s ->
                val d = s.optJSONArray("days")
                Schedule(
                    id = s.optString("id"), name = s.optString("name"),
                    days = if (d == null) emptySet() else (0 until d.length()).map { d.optInt(it) }.toSet(),
                    start = s.optInt("start"), end = s.optInt("end"),
                    allowed = s.optJSONArray("allowed").objects().associate { it.optString("pkg") to it.optString("name") },
                )
            }.filter { it.start in 0..1439 && it.end in 0..1439 && it.start != it.end },
            dailyMinutes = if (o.isNull("daily_minutes")) null else o.optInt("daily_minutes").takeIf { it > 0 },
            requests = o.optJSONArray("requests").objects().map { r ->
                TimeRequest(r.optString("id"), r.optString("kind"), r.optString("target"), r.optString("name"),
                    r.optInt("minutes"), r.optString("status"), if (r.isNull("granted")) 0 else r.optInt("granted"), r.optString("day"))
            },
        )
    }
}
