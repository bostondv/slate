package com.slate.tv.data.sync

import com.slate.tv.core.aesGcm
import com.slate.tv.core.pbkdf2Sha256
import com.slate.tv.core.secureRandomBytes
import com.slate.tv.core.sha256
import com.slate.tv.core.toHex
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Zero-backend, user-owned backup codec using AES-256-GCM authenticated encryption
 * with PBKDF2WithHmacSHA256 key derivation.
 *
 * Wire format: `"SLATE1:" + Base64(salt[16] || iv[12] || ciphertext_with_gcm_tag[16+])`
 */
object EncryptedBackupCodec {

    const val PREFIX = "SLATE1:"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BYTES = 32
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BYTES = 16

    /**
     * Encrypts [plainJson] using a key derived from [passphrase] and returns a portable
     * `"SLATE1:"`-prefixed Base64 string.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun encrypt(plainJson: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "Passphrase must not be blank." }

        val salt = secureRandomBytes(SALT_BYTES)
        val iv = secureRandomBytes(IV_BYTES)
        val keyBytes = deriveKeyBytes(passphrase, salt)

        return try {
            val ciphertext = aesGcm(true, keyBytes, iv, null, plainJson.encodeToByteArray())
            PREFIX + Base64.Default.encode(salt + iv + ciphertext)
        } finally {
            keyBytes.fill(0)
        }
    }

    /**
     * Decrypts a `"SLATE1:"`-prefixed backup string using [passphrase].
     *
     * @throws IllegalArgumentException if the prefix/encoding is invalid, the payload is truncated
     * or tampered with, or the passphrase is incorrect.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun decrypt(encoded: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "Passphrase must not be blank." }

        val trimmed = encoded.trim()
        require(trimmed.startsWith(PREFIX)) { "Unsupported backup format (expected $PREFIX prefix)." }

        val payloadBase64 = trimmed.removePrefix(PREFIX)
        val combined = try {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(payloadBase64)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Malformed Base64 backup payload.", e)
        }

        val minSize = SALT_BYTES + IV_BYTES + GCM_TAG_BYTES
        require(combined.size >= minSize) { "Backup payload is truncated or incomplete." }

        val salt = combined.copyOfRange(0, SALT_BYTES)
        val iv = combined.copyOfRange(SALT_BYTES, SALT_BYTES + IV_BYTES)
        val ciphertext = combined.copyOfRange(SALT_BYTES + IV_BYTES, combined.size)
        val keyBytes = deriveKeyBytes(passphrase, salt)

        return try {
            aesGcm(false, keyBytes, iv, null, ciphertext).decodeToString()
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong passphrase or tampered backup payload.", e)
        } finally {
            keyBytes.fill(0)
        }
    }

    /**
     * Computes a deterministic lowercase hex SHA-256 digest for a profile PIN.
     */
    fun sha256Pin(pin: String): String = sha256(pin.encodeToByteArray()).toHex()

    private fun deriveKeyBytes(passphrase: String, salt: ByteArray): ByteArray =
        pbkdf2Sha256(passphrase, salt, PBKDF2_ITERATIONS, KEY_BYTES)
}
