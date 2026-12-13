package com.slate.tv.data.sync

import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Zero-backend, user-owned backup codec using AES-256-GCM authenticated encryption
 * with PBKDF2WithHmacSHA256 key derivation.
 *
 * Wire format: `"SLATE1:" + Base64(salt[16] || iv[12] || ciphertext_with_gcm_tag[16+])`
 */
object EncryptedBackupCodec {

    const val PREFIX = "SLATE1:"
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

    private val secureRandom = SecureRandom()

    /**
     * Encrypts [plainJson] using a key derived from [passphrase] and returns a portable
     * `"SLATE1:"`-prefixed Base64 string.
     */
    fun encrypt(plainJson: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "Passphrase must not be blank." }

        val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
        val iv = ByteArray(IV_BYTES).also(secureRandom::nextBytes)
        val keyBytes = deriveKeyBytes(passphrase, salt)

        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, iv),
            )
            val ciphertext = cipher.doFinal(plainJson.toByteArray(StandardCharsets.UTF_8))

            val combined = ByteArray(SALT_BYTES + IV_BYTES + ciphertext.size)
            System.arraycopy(salt, 0, combined, 0, SALT_BYTES)
            System.arraycopy(iv, 0, combined, SALT_BYTES, IV_BYTES)
            System.arraycopy(ciphertext, 0, combined, SALT_BYTES + IV_BYTES, ciphertext.size)

            PREFIX + Base64.getEncoder().encodeToString(combined)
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
    fun decrypt(encoded: String, passphrase: String): String {
        require(passphrase.isNotBlank()) { "Passphrase must not be blank." }

        val trimmed = encoded.trim()
        require(trimmed.startsWith(PREFIX)) { "Unsupported backup format (expected $PREFIX prefix)." }

        val payloadBase64 = trimmed.removePrefix(PREFIX)
        val combined = try {
            Base64.getDecoder().decode(payloadBase64)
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
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, iv),
            )
            val plaintext = cipher.doFinal(ciphertext)
            String(plaintext, StandardCharsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("Wrong passphrase or tampered backup payload.", e)
        } finally {
            keyBytes.fill(0)
        }
    }

    /**
     * Computes a deterministic lowercase hex SHA-256 digest for a profile PIN.
     */
    fun sha256Pin(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(pin.toByteArray(StandardCharsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val hex = (byte.toInt() and 0xFF).toString(16)
                if (hex.length == 1) append('0')
                append(hex)
            }
        }
    }

    private fun deriveKeyBytes(passphrase: String, salt: ByteArray): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
