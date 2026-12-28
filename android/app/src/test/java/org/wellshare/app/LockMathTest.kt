package org.wellshare.app

/**
 * Plain-Kotlin checks for the uninstall password. Run from the android/ folder:
 *   kotlinc app/src/main/java/org/wellshare/app/LockMath.kt app/src/test/java/org/wellshare/app/LockMathTest.kt -include-runtime -d l.jar && java -cp l.jar org.wellshare.app.LockMathTestKt
 */
private var failed = 0
private fun expect(cond: Boolean, msg: String) {
    if (cond) println("  ok    $msg") else { failed++; println("  FAIL  $msg") }
}

fun main() {
    println("LockMath")
    expect(LockMath.problem("12345") != null, "a password under 6 characters is refused")
    expect(LockMath.problem("x".repeat(65)) != null, "a password over 64 characters is refused")
    expect(LockMath.problem("123456") == null, "6 characters are fine")
    val ideas = List(200) { LockMath.suggest() }
    expect(ideas.all { Regex("[a-z]+-[a-z]+-[0-9]{3}").matches(it) && LockMath.problem(it) == null }, "suggested passwords look like river-mango-482")
    expect(ideas.all { it.split('-').let { p -> p[0] != p[1] } } && ideas.toSet().size > 190, "and are different each time")

    val stored = LockMath.hash("Hare 108 ॐ")
    expect(LockMath.matches("Hare 108 ॐ", stored), "the right password opens it")
    expect(!LockMath.matches("hare 108 ॐ", stored), "capital letters matter")
    expect(!LockMath.matches("", stored), "an empty password doesn't open it")
    expect("Hare" !in stored, "the password itself is not in what is stored")
    expect(LockMath.hash("Hare 108 ॐ") != stored, "the same password is stored differently each time (salt)")
    expect(!LockMath.matches("x", "") && !LockMath.matches("x", "1:2") && !LockMath.matches("x", "a:b:c"), "damaged data never opens it")
    // Known answer (Python: hashlib.pbkdf2_hmac("sha256", b"password", b"salt", 4096))
    expect(LockMath.hash("password", "salt".toByteArray(), 4096) == "4096:c2FsdA==:xeR41ZKIyEGqUw22hFxMjZYok6ABzk4RpJY4c6qYE0o=", "PBKDF2-HMAC-SHA256 gives the standard result")

    val h = 60 * 60 * 1000L
    expect(LockMath.pauseLeft(2, 0) == 0L, "no pause after 2 wrong tries")
    expect(LockMath.pauseLeft(3, 0) == 24 * h, "24 hours after 3 wrong tries")
    expect(LockMath.pauseLeft(3, 23 * h) == h, "the pause counts down")
    expect(LockMath.pauseLeft(3, 24 * h) == 0L, "and ends after 24 hours")
    expect(LockMath.pauseLeft(3, -5 * h) == 24 * h, "it is never longer than 24 hours")
    expect(LockMath.since(100, 1_000, 7, clock = 100 + 48 * h, uptime = 1_000 + h, boot = 7) == h, "moving the clock forward doesn't end the pause")
    expect(LockMath.since(100, 9 * h, 7, clock = 100 + 2 * h, uptime = 5_000, boot = 8) == 2 * h, "after a restart the clock is used")
    expect(LockMath.since(9 * h, 1_000, 7, clock = 8 * h, uptime = 50, boot = 8) == 0L, "a clock set back counts as no time")

    if (failed > 0) { println("$failed FAILED"); kotlin.system.exitProcess(1) }
    println("All uninstall-password checks passed")
}
