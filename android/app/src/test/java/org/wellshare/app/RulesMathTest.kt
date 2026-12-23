package org.wellshare.app

import java.time.LocalDateTime

/**
 * Plain-Kotlin checks for quiet hours, blocks, limits and extra time. Run from the android/ folder:
 *   kotlinc app/src/main/java/org/wellshare/app/RulesMath.kt app/src/test/java/org/wellshare/app/RulesMathTest.kt -include-runtime -d r.jar && java -cp r.jar org.wellshare.app.RulesMathTestKt
 */
private var failed = 0
private fun expect(cond: Boolean, msg: String) {
    if (cond) println("  ok    $msg") else { failed++; println("  FAIL  $msg") }
}
private const val IG = "com.instagram.android"
private const val YT = "com.google.android.youtube"
private const val DIALER = "com.android.dialer"
private val SAFE = setOf(DIALER, "org.wellshare.app")

// 2026-12-23 is a Wednesday
private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, day, h, m)
private fun check(pkg: String, now: LocalDateTime, r: Rules, a: Allowance = Allowance(), app: Long = 0, total: Long = 0, ms: Long = 0) =
    RulesMath.decide(pkg, now, ms, r, a, SAFE, app, total)

fun main() {
    val bed = Schedule("bed", "Bedtime", setOf(1, 2, 3, 4, 7), 23 * 60, 6 * 60, mapOf("com.spotify.music" to "Spotify"))
    val study = Schedule("study", "Study time", setOf(1, 2, 3, 4, 5), 18 * 60, 20 * 60)

    println("Quiet hours")
    expect(RulesMath.isActive(bed, at(23, 23, 0)), "starts at 11 pm sharp")
    expect(!RulesMath.isActive(bed, at(23, 22, 59)), "not a minute earlier")
    expect(RulesMath.isActive(bed, at(24, 5, 59)), "still on at 5:59 the next morning")
    expect(!RulesMath.isActive(bed, at(24, 6, 0)), "off at 6 am sharp")
    expect(RulesMath.isActive(bed, at(25, 2)), "Thursday night runs into Friday morning")
    expect(!RulesMath.isActive(bed, at(25, 23, 30)), "no bedtime on Friday night")
    expect(!RulesMath.isActive(bed, at(26, 2)), "so Saturday morning is free")
    expect(RulesMath.isActive(bed, at(28, 1)), "Sunday night runs into Monday (week wraps)")
    expect(RulesMath.isActive(study, at(23, 19)) && !RulesMath.isActive(study, at(26, 19)), "study time on Wednesday, not Saturday")
    expect(RulesMath.nextStart(study, at(25, 21)) == at(28, 18), "after Friday, study time is next on Monday")
    val r = Rules(schedules = listOf(bed, study))
    expect(RulesMath.current(r, at(23, 19))?.id == "study" && RulesMath.current(r, at(23, 12)) == null, "finds the active one")
    expect(RulesMath.upcoming(r, at(23, 12))?.first?.id == "study", "finds the one that starts soonest")

    println("What may open")
    expect(check(IG, at(23, 23, 30), r).reason == Reason.QUIET_HOURS, "Instagram is closed at bedtime")
    expect(check("com.spotify.music", at(23, 23, 30), r).reason == null, "an allowed app still opens")
    expect(check(DIALER, at(23, 23, 30), r.copy(dailyMinutes = 15, blockedApps = mapOf(DIALER to "Phone")), total = 9999).reason == null, "calls always work, whatever is set")
    expect(check(IG, at(23, 17, 50), r).recheckSec == 601L, "looks again right when study time starts")
    expect(check(IG, at(23, 12), r).recheckSec == RulesMath.MAX_RECHECK, "at least every 30 minutes")
    expect(check(IG, at(23, 12), Rules(blockedApps = mapOf(IG to "Instagram"))).let { it.reason == Reason.BLOCKED_APP && it.name == "Instagram" }, "a blocked app never opens")
    val lim = Rules(limits = listOf(AppLimit(IG, "Instagram", 30)), dailyMinutes = 120)
    expect(check(IG, at(23, 12), lim, app = 1799, total = 1799).let { it.reason == null && it.recheckSec == 2L }, "one second left: open, checked right after")
    expect(check(IG, at(23, 12), lim, app = 1800, total = 1800).reason == Reason.APP_TIMER, "app timer runs out")
    expect(check(YT, at(23, 12), lim, total = 7200).reason == Reason.DAILY_LIMIT, "daily limit closes other apps too")
    expect(check(YT, at(23, 12), lim, total = 7000).recheckSec == 201L, "daily limit is checked when it runs out")

    println("Websites")
    val sites = setOf("instagram.com", "example.co.in")
    expect(RulesMath.blockedSite("instagram.com", sites) == "instagram.com", "the site itself")
    expect(RulesMath.blockedSite("help.instagram.com", sites) == "instagram.com", "and its sub-sites")
    expect(RulesMath.blockedSite("notinstagram.com", sites) == null, "but not a site that only ends the same way")

    println("Extra time")
    fun req(id: String, kind: String, target: String, granted: Int, status: String = "approved", day: String = "2026-12-23") =
        TimeRequest(id, kind, target, "", 15, status, granted, day)
    fun apply(old: Allowance, rules: Rules, app: Long = 0, total: Long = 0, ms: Long = 0, today: String = "2026-12-23") =
        RulesMath.applyApproved(old, rules, today, ms, { app }, { total })
    var a = apply(Allowance(), lim.copy(requests = listOf(req("1", "app", IG, 15))), app = 1800)
    expect(a.apps[IG] == 2700L, "30 minutes used + 15 approved = 45 minutes")
    expect(check(IG, at(23, 12), lim, a, app = 2600, total = 2600).reason == null && check(IG, at(23, 12), lim, a, app = 2700, total = 2700).reason == Reason.APP_TIMER, "opens again, and closes after the extra time")
    a = apply(a, lim.copy(requests = listOf(req("1", "app", IG, 15))), app = 2700)
    expect(a.apps[IG] == 2700L, "the same approval is only counted once")
    a = apply(a, lim.copy(requests = listOf(req("2", "app", IG, 10), req("1", "app", IG, 15))), app = 2700)
    expect(a.apps[IG] == 3300L, "a second approval adds up")
    a = apply(Allowance(), lim.copy(requests = listOf(req("1", "app", IG, 15))), app = 7200)
    expect(a.apps[IG] == 8100L, "far over the limit, 15 minutes is still 15 minutes")
    expect(apply(Allowance(), lim.copy(requests = listOf(req("1", "app", IG, 0, "pending"), req("2", "app", IG, 0, "declined")))).apps.isEmpty(), "pending or declined gives nothing")
    expect(apply(Allowance(), lim.copy(requests = listOf(req("1", "app", IG, 15, day = "2026-12-22")))).apps.isEmpty(), "yesterday's approval doesn't count today")
    expect(apply(a, lim, today = "2026-12-24") == Allowance(day = "2026-12-24"), "extra time ends at midnight")
    expect(check(IG, at(24, 12), lim, a, app = 1800, total = 1800).reason == Reason.APP_TIMER, "even if the phone hasn't refreshed yet")
    val d = apply(Allowance(), lim.copy(requests = listOf(req("1", "daily", "", 30))), total = 7300)
    expect(check(YT, at(23, 12), lim, d, total = 9000).reason == null && check(YT, at(23, 12), lim, d, total = 9100).reason == Reason.DAILY_LIMIT, "extra daily time counts from now")
    val p = apply(Allowance(), r.copy(requests = listOf(req("1", "schedule", "study", 20))), ms = 1_000_000)
    expect(check(IG, at(23, 19), r, p, ms = 1_000_000).let { it.reason == null && it.recheckSec == 1201L }, "study time opens for 20 minutes")
    expect(check(IG, at(23, 19, 20), r, p, ms = 1_000_000 + 1_200_000).reason == Reason.QUIET_HOURS, "and closes again after them")
    expect(check(IG, at(23, 23, 30), r, p, ms = 1_000_000).reason == Reason.QUIET_HOURS, "a pass for study time doesn't open bedtime")

    println(if (failed == 0) "\nAll passed" else "\n$failed FAILED")
    if (failed > 0) kotlin.system.exitProcess(1)
}
