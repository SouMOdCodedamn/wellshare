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
    expect(LockMath.problem("12345", "12345") != null, "a password under 6 characters is refused")
    expect(LockMath.problem("123456", "123457") != null, "two different passwords are refused")
    expect(LockMath.problem("123456", "123456") == null, "a matching password of 6 characters is fine")

    val stored = LockMath.hash("Hare 108 ॐ")
    expect(LockMath.matches("Hare 108 ॐ", stored), "the right password opens it")
    expect(!LockMath.matches("hare 108 ॐ", stored), "capital letters matter")
    expect(!LockMath.matches("", stored), "an empty password doesn't open it")
    expect("Hare" !in stored, "the password itself is not in what is stored")
    expect(LockMath.hash("Hare 108 ॐ") != stored, "the same password is stored differently each time (salt)")
    expect(!LockMath.matches("x", "") && !LockMath.matches("x", "1:2") && !LockMath.matches("x", "a:b:c"), "damaged data never opens it")
    // Known answer (Python: hashlib.pbkdf2_hmac("sha256", b"password", b"salt", 4096))
    expect(LockMath.hash("password", "salt".toByteArray(), 4096) == "4096:c2FsdA==:xeR41ZKIyEGqUw22hFxMjZYok6ABzk4RpJY4c6qYE0o=", "PBKDF2-HMAC-SHA256 gives the standard result")

    val t = 1_000_000L
    expect(LockMath.waitLeft(4, t, t) == 0L, "no wait after 4 wrong tries")
    expect(LockMath.waitLeft(5, t, t) == 60_000L, "one minute after 5 wrong tries")
    expect(LockMath.waitLeft(9, t, t + 59_000) == 1_000L, "the wait counts down")
    expect(LockMath.waitLeft(5, t, t + 60_000) == 0L, "then one more try is allowed")
    expect(LockMath.waitLeft(5, t, t - 5_000) == 0L, "a clock set back doesn't lock the student out")

    if (failed > 0) { println("$failed FAILED"); kotlin.system.exitProcess(1) }
    println("All uninstall-password checks passed")
}
