package org.wellshare.app

import java.time.LocalDateTime

/** A daily app timer set by the mentor. */
data class AppLimit(val pkg: String, val name: String, val minutes: Int)

/** Weekly quiet hours. Days are 1 = Monday ... 7 = Sunday; end before start means it ends the next day. */
data class Schedule(
    val id: String, val name: String, val days: Set<Int>, val start: Int, val end: Int,
    val allowed: Map<String, String> = emptyMap(),
)

/** "Ask for more time". kind is app, daily or schedule; target is the app id or schedule id. */
data class TimeRequest(
    val id: String, val kind: String, val target: String, val name: String,
    val minutes: Int, val status: String, val granted: Int, val day: String,
)

/** Everything the mentor set for this phone. */
data class Rules(
    val limits: List<AppLimit> = emptyList(),
    val blockedApps: Map<String, String> = emptyMap(),
    val blockedSites: Set<String> = emptySet(),
    val schedules: List<Schedule> = emptyList(),
    val dailyMinutes: Int? = null,
    val requests: List<TimeRequest> = emptyList(),
) {
    val isEmpty: Boolean get() = limits.isEmpty() && blockedApps.isEmpty() && blockedSites.isEmpty() && schedules.isEmpty() && dailyMinutes == null
}

/** Extra time the mentor approved, worked out once per request and only valid on that day. */
data class Allowance(
    val day: String = "",
    val apps: Map<String, Long> = emptyMap(),        // app id -> seconds allowed today
    val total: Long = 0,                             // seconds allowed today for the whole phone
    val passUntil: Map<String, Long> = emptyMap(),   // schedule id -> open until (epoch ms)
    val seen: Set<String> = emptySet(),
)

enum class Reason { BLOCKED_APP, QUIET_HOURS, APP_TIMER, DAILY_LIMIT, BLOCKED_SITE }

/** reason null = the app may stay open; look again after recheckSec. */
data class Decision(val reason: Reason?, val name: String = "", val target: String = "", val minutes: Int = 0, val until: Int = 0, val recheckSec: Long = RulesMath.MAX_RECHECK)

/** Decides what may open and when. Pure Kotlin (no Android calls), unit-tested. */
object RulesMath {
    const val MAX_RECHECK = 30 * 60L

    fun isActive(s: Schedule, now: LocalDateTime): Boolean {
        val day = now.dayOfWeek.value
        val min = now.hour * 60 + now.minute
        if (s.start < s.end) return day in s.days && min >= s.start && min < s.end
        val yesterday = if (day == 1) 7 else day - 1
        return (day in s.days && min >= s.start) || (yesterday in s.days && min < s.end)
    }

    /** The next time a schedule begins, looking up to a week ahead. */
    fun nextStart(s: Schedule, now: LocalDateTime): LocalDateTime? {
        for (i in 0..7L) {
            val at = now.toLocalDate().plusDays(i).atTime(s.start / 60, s.start % 60)
            if (at.dayOfWeek.value in s.days && at.isAfter(now)) return at
        }
        return null
    }

    /** The quiet hours that matter now: the active one, or else the one that starts soonest. */
    fun current(rules: Rules, now: LocalDateTime): Schedule? = rules.schedules.firstOrNull { isActive(it, now) }

    fun upcoming(rules: Rules, now: LocalDateTime): Pair<Schedule, LocalDateTime>? =
        rules.schedules.mapNotNull { s -> nextStart(s, now)?.let { s to it } }.minByOrNull { it.second }

    /** The rule that blocks this site, or null. "instagram.com" also covers "help.instagram.com". */
    fun blockedSite(domain: String, blocked: Set<String>): String? =
        blocked.firstOrNull { domain == it || domain.endsWith(".$it") }

    /**
     * Turns newly approved requests into extra time. The minutes count from the moment the phone hears
     * about them, so "15 more minutes" really is 15, even if the limit was passed long ago.
     */
    fun applyApproved(
        old: Allowance, rules: Rules, today: String, nowMs: Long,
        usedApp: (String) -> Long, usedTotal: () -> Long,
    ): Allowance {
        var a = if (old.day == today) old else Allowance(day = today)
        for (r in rules.requests.reversed()) { // oldest first
            if (r.status != "approved" || r.granted <= 0 || r.day != today || r.id in a.seen) continue
            val extra = r.granted * 60L
            a = when (r.kind) {
                "app" -> {
                    val limit = (rules.limits.firstOrNull { it.pkg == r.target }?.minutes ?: 0) * 60L
                    val base = maxOf(limit, a.apps[r.target] ?: 0L, usedApp(r.target))
                    a.copy(apps = a.apps + (r.target to base + extra))
                }
                "daily" -> a.copy(total = maxOf((rules.dailyMinutes ?: 0) * 60L, a.total, usedTotal()) + extra)
                "schedule" -> a.copy(passUntil = a.passUntil + (r.target to maxOf(nowMs, a.passUntil[r.target] ?: 0L) + extra * 1000))
                else -> a
            }
            a = a.copy(seen = a.seen + r.id)
        }
        return a
    }

    /** Seconds allowed today for an app timer, including approved extra time. */
    fun allowedForApp(l: AppLimit, a: Allowance, today: String): Long =
        maxOf(l.minutes * 60L, if (a.day == today) a.apps[l.pkg] ?: 0L else 0L)

    fun allowedToday(minutes: Int, a: Allowance, today: String): Long =
        maxOf(minutes * 60L, if (a.day == today) a.total else 0L)

    fun decide(
        pkg: String, now: LocalDateTime, nowMs: Long, rules: Rules, a: Allowance, safe: Set<String>,
        usedApp: Long, usedTotal: Long,
    ): Decision {
        if (pkg in safe) return Decision(null)
        val today = now.toLocalDate().toString()
        rules.blockedApps[pkg]?.let { return Decision(Reason.BLOCKED_APP, it.ifBlank { pkg }, pkg) }

        var recheck = MAX_RECHECK
        for (s in rules.schedules) {
            if (isActive(s, now)) {
                if (pkg in s.allowed) continue
                val pass = a.passUntil[s.id] ?: 0L
                if (pass <= nowMs) return Decision(Reason.QUIET_HOURS, s.name, s.id, until = s.end)
                recheck = minOf(recheck, (pass - nowMs) / 1000 + 1)
            } else {
                nextStart(s, now)?.let { recheck = minOf(recheck, java.time.Duration.between(now, it).seconds + 1) }
            }
        }
        rules.limits.firstOrNull { it.pkg == pkg }?.let { l ->
            val allowed = allowedForApp(l, a, today)
            if (usedApp >= allowed) return Decision(Reason.APP_TIMER, l.name, l.pkg, l.minutes)
            recheck = minOf(recheck, allowed - usedApp + 1)
        }
        rules.dailyMinutes?.let { m ->
            val allowed = allowedToday(m, a, today)
            if (usedTotal >= allowed) return Decision(Reason.DAILY_LIMIT, minutes = m)
            recheck = minOf(recheck, allowed - usedTotal + 1)
        }
        return Decision(null, recheckSec = recheck.coerceIn(1, MAX_RECHECK))
    }
}
