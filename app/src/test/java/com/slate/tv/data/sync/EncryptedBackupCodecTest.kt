package com.slate.tv.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class EncryptedBackupCodecTest {

    @Test
    fun `roundtrip encryption and decryption preserves payload`() {
        val plainJson = """
            {
              "version": 1,
              "playlists": [{"name": "Living Room TV", "host": "http://tv.example:8080"}],
              "profiles": [{"name": "Family", "isKids": false, "pinHash": "${EncryptedBackupCodec.sha256Pin("1234")}"}],
              "savedItems": ["MOVIE:tmdb:693134", "SERIES:tmdb:1396"],
              "note": "Dune: Part Two — 4K 日本語"
            }
        """.trimIndent()

        val encrypted = EncryptedBackupCodec.encrypt(plainJson, "correct-horse-battery-staple")
        assertTrue(encrypted.startsWith(EncryptedBackupCodec.PREFIX))

        val decrypted = EncryptedBackupCodec.decrypt(encrypted, "correct-horse-battery-staple")
        assertEquals(plainJson, decrypted)
    }

    @Test
    fun `encrypt produces distinct ciphertext with fresh random salt and iv`() {
        val plainJson = """{"playlists":["a"]}"""
        val first = EncryptedBackupCodec.encrypt(plainJson, "household-pass")
        val second = EncryptedBackupCodec.encrypt(plainJson, "household-pass")

        assertNotEquals(first, second)
        assertEquals(plainJson, EncryptedBackupCodec.decrypt(first, "household-pass"))
        assertEquals(plainJson, EncryptedBackupCodec.decrypt(second, "household-pass"))
    }

    @Test
    fun `wrong passphrase throws IllegalArgumentException`() {
        val encrypted = EncryptedBackupCodec.encrypt("""{"secret":true}""", "right-passphrase")

        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.decrypt(encrypted, "wrong-passphrase")
        }
    }

    @Test
    fun `tampered ciphertext throws IllegalArgumentException`() {
        val encrypted = EncryptedBackupCodec.encrypt("""{"profiles":[{"id":1}]}""", "my-passphrase")
        val rawBytes = Base64.getDecoder().decode(encrypted.removePrefix(EncryptedBackupCodec.PREFIX))
        // Flip a bit in the trailing GCM ciphertext/tag region
        rawBytes[rawBytes.lastIndex] = (rawBytes[rawBytes.lastIndex].toInt() xor 0xFF).toByte()
        val tampered = EncryptedBackupCodec.PREFIX + Base64.getEncoder().encodeToString(rawBytes)

        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.decrypt(tampered, "my-passphrase")
        }
    }

    @Test
    fun `missing prefix or truncated payload throws IllegalArgumentException`() {
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.decrypt("LEGACY:abc123", "passphrase")
        }
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.decrypt("SLATE1:not-valid-base64!!!", "passphrase")
        }
        val tooShort = EncryptedBackupCodec.PREFIX + Base64.getEncoder().encodeToString(ByteArray(10))
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.decrypt(tooShort, "passphrase")
        }
    }

    @Test
    fun `blank passphrase is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.encrypt("{}", "   ")
        }
        val encrypted = EncryptedBackupCodec.encrypt("{}", "valid")
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.decrypt(encrypted, "")
        }
    }

    @Test
    fun `sha256Pin is deterministic 64 char lowercase hex`() {
        val hash1 = EncryptedBackupCodec.sha256Pin("1234")
        val hash2 = EncryptedBackupCodec.sha256Pin("1234")
        val other = EncryptedBackupCodec.sha256Pin("4321")

        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertEquals("03ac674216f3e15c761ee1a5e255f067953623c8b388b4459e13f978d7c846f4", hash1)
        assertNotEquals(hash1, other)
    }
}
