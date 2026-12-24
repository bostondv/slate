package com.slate.tv.data.repo

import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PIN hashes are `pbkdf2$<iterations>$<salt>$<hash>`; bare hex is the old unsalted SHA-256. */
internal object PinHash {
    private const val ITERATIONS = 100_000
    private const val PREFIX = "pbkdf2$"

    fun create(pin: String): String {
        val trimmed = pin.trim()
        if (trimmed.isEmpty()) return ""
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val encoder = Base64.getEncoder()
        return "$PREFIX$ITERATIONS$${encoder.encodeToString(salt)}$" +
            encoder.encodeToString(derive(trimmed, salt, ITERATIONS))
    }

    fun isLegacy(stored: String) = stored.isNotEmpty() && !stored.startsWith(PREFIX)

    fun matches(pin: String, stored: String): Boolean {
        val trimmed = pin.trim()
        if (trimmed.isEmpty() || stored.isEmpty()) return false
        if (isLegacy(stored)) {
            val hex = MessageDigest.getInstance("SHA-256").digest(trimmed.toByteArray())
                .joinToString("") { "%02x".format(it) }
            return MessageDigest.isEqual(hex.toByteArray(), stored.toByteArray())
        }
        return runCatching {
            val (_, iterations, salt, hash) = stored.split('$')
            val decoder = Base64.getDecoder()
            MessageDigest.isEqual(derive(trimmed, decoder.decode(salt), iterations.toInt()), decoder.decode(hash))
        }.getOrDefault(false)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, iterations, 256))
            .encoded
}

/** After five wrong PINs in a row, each further try has to wait twice as long as the last. */
internal class PinAttempts(
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun remainingMs(profileId: Long): Long {
        val until = prefs.getLong("pin_until_$profileId", 0L)
        // A clock moved backwards must not extend the wait past the longest delay
        return (until - now()).coerceIn(0L, MAX_DELAY_MS)
    }

    fun failed(profileId: Long) {
        val failures = prefs.getInt("pin_fail_$profileId", 0) + 1
        val edit = prefs.edit().putInt("pin_fail_$profileId", failures)
        if (failures >= FREE_TRIES) {
            val delay = (FIRST_DELAY_MS shl (failures - FREE_TRIES).coerceAtMost(10)).coerceAtMost(MAX_DELAY_MS)
            edit.putLong("pin_until_$profileId", now() + delay)
        }
        edit.apply()
    }

    fun succeeded(profileId: Long) {
        prefs.edit().remove("pin_fail_$profileId").remove("pin_until_$profileId").apply()
    }

    companion object {
        const val FREE_TRIES = 5
        const val FIRST_DELAY_MS = 30_000L
        const val MAX_DELAY_MS = 15 * 60_000L
    }
}
