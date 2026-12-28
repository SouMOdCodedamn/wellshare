package org.wellshare.app

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The optional uninstall password: checking it, and the pause after wrong tries. Pure Kotlin (no Android calls), unit-tested. */
object LockMath {
    const val MIN_LENGTH = 6
    const val MAX_LENGTH = 64
    /** Wrong tries in a row before the pause. */
    const val TRIES = 3
    const val PAUSE_MS = 24 * 60 * 60 * 1000L
    private const val ROUNDS = 120_000

    private val WORDS = listOf(
        "river", "mango", "cloud", "lamp", "tiger", "maple", "ocean", "pearl", "comet", "garden", "violet", "falcon",
        "cedar", "lotus", "breeze", "copper", "meadow", "rocket", "saffron", "island", "piano", "walnut", "coral", "ember",
        "forest", "kite", "lemon", "marble", "orbit", "pebble", "sunset", "willow",
    )

    /** An easy password that nobody uses anywhere else, like "river-mango-482". */
    fun suggest(r: SecureRandom = SecureRandom()): String {
        val two = WORDS.shuffled(r).take(2)
        return "${two[0]}-${two[1]}-${100 + r.nextInt(900)}"
    }

    /** What is wrong with a new password, or null if it can be used. */
    fun problem(password: String): String? = when {
        password.length < MIN_LENGTH -> "Use at least $MIN_LENGTH characters."
        password.length > MAX_LENGTH -> "Use at most $MAX_LENGTH characters."
        else -> null
    }

    fun hash(password: String, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }, rounds: Int = ROUNDS): String {
        val e = Base64.getEncoder()
        return "$rounds:${e.encodeToString(salt)}:${e.encodeToString(derive(password, salt, rounds))}"
    }

    fun matches(password: String, stored: String): Boolean = try {
        val (rounds, salt, hash) = stored.split(':')
        val d = Base64.getDecoder()
        MessageDigest.isEqual(derive(password, d.decode(salt), rounds.toInt()), d.decode(hash))
    } catch (_: Exception) {
        false
    }

    /** What is left of the pause, in ms. 0 = the student can try. */
    fun pauseLeft(tries: Int, sinceLastTry: Long): Long =
        if (tries < TRIES) 0L else (PAUSE_MS - sinceLastTry.coerceAtLeast(0L)).coerceAtLeast(0L)

    /** Time since the last try. The phone's uptime is used while it hasn't restarted, so changing the clock doesn't matter. */
    fun since(lastClock: Long, lastUptime: Long, lastBoot: Int, clock: Long, uptime: Long, boot: Int): Long =
        (if (boot == lastBoot) uptime - lastUptime else clock - lastClock).coerceAtLeast(0L)

    private fun derive(password: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded
}
