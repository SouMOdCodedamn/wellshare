package org.wellshare.app

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The uninstall password, kept only as a salted hash. Pure Kotlin (no Android calls), unit-tested. */
object LockMath {
    const val MIN_LENGTH = 6
    /** After this many wrong tries in a row the student has to wait. */
    const val FREE_TRIES = 5
    const val WAIT_MS = 60_000L
    private const val ROUNDS = 120_000

    /** What is wrong with a new password, or null if it can be used. */
    fun problem(password: String, again: String): String? = when {
        password.length < MIN_LENGTH -> "Use at least $MIN_LENGTH characters."
        password != again -> "The two passwords aren't the same."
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

    /** How long to wait before the next try, in ms. 0 = try now. A clock set back doesn't lock anyone out for longer. */
    fun waitLeft(tries: Int, lastTryAt: Long, now: Long): Long =
        if (tries < FREE_TRIES || now < lastTryAt) 0L else (lastTryAt + WAIT_MS - now).coerceAtLeast(0L)

    private fun derive(password: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded
}
