package com.slate.tv.core

import com.slate.tv.data.cloud.CloudCrypto
import com.slate.tv.data.cloud.Entitlement
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CryptoTest {
    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    // ---- AES-256-GCM NIST SP 800-38D known-answer vectors ----

    @Test
    fun aes256GcmNistTestCase13Empty() {
        val key = ByteArray(32)
        val nonce = ByteArray(12)
        val expectedTag = hexToBytes("530f8afbc74536b9a963b4f1c4cb738b")

        val sealed = aesGcm(true, key, nonce, null, ByteArray(0))
        assertContentEquals(expectedTag, sealed)

        val opened = aesGcm(false, key, nonce, null, sealed)
        assertContentEquals(ByteArray(0), opened)
    }

    @Test
    fun aes256GcmNistTestCase14SingleBlock() {
        val key = ByteArray(32)
        val nonce = ByteArray(12)
        val pt = ByteArray(16)
        val expectedCt = hexToBytes("cea7403d4d606b6e074ec5d3baf39d18")
        val expectedTag = hexToBytes("d0d1c8a799996bf0265b98b5d48ab919")

        val sealed = aesGcm(true, key, nonce, null, pt)
        assertContentEquals(expectedCt + expectedTag, sealed)

        val opened = aesGcm(false, key, nonce, null, sealed)
        assertContentEquals(pt, opened)
    }

    @Test
    fun aes256GcmNistTestCase15MultiBlock() {
        val key = hexToBytes("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308")
        val nonce = hexToBytes("cafebabefacedbaddecaf888")
        val pt = hexToBytes(
            "d9313225f88406e5a55909c5aff5269a" +
                "86a7a9531534f7da2e4c303d8a318a72" +
                "1c3c0c95956809532fcf0e2449a6b525" +
                "b16aedf5aa0de657ba637b391aafd255",
        )
        val expectedCt = hexToBytes(
            "522dc1f099567d07f47f37a32a84427d" +
                "643a8cdcbfe5c0c97598a2bd2555d1aa" +
                "8cb08e48590dbb3da7b08b1056828838" +
                "c5f61e6393ba7a0abcc9f662898015ad",
        )
        val expectedTag = hexToBytes("b094dac5d93471bdec1a502270e3cc6c")

        val sealed = aesGcm(true, key, nonce, null, pt)
        assertContentEquals(expectedCt + expectedTag, sealed)

        val opened = aesGcm(false, key, nonce, null, sealed)
        assertContentEquals(pt, opened)
    }

    @Test
    fun aes256GcmNistTestCase16WithAad() {
        val key = hexToBytes("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308")
        val nonce = hexToBytes("cafebabefacedbaddecaf888")
        val aad = hexToBytes("feedfacedeadbeeffeedfacedeadbeefabaddad2")
        val pt = hexToBytes(
            "d9313225f88406e5a55909c5aff5269a" +
                "86a7a9531534f7da2e4c303d8a318a72" +
                "1c3c0c95956809532fcf0e2449a6b525" +
                "b16aedf5aa0de657ba637b39",
        )
        val expectedCt = hexToBytes(
            "522dc1f099567d07f47f37a32a84427d" +
                "643a8cdcbfe5c0c97598a2bd2555d1aa" +
                "8cb08e48590dbb3da7b08b1056828838" +
                "c5f61e6393ba7a0abcc9f662",
        )
        val expectedTag = hexToBytes("76fc6ece0f4e1768cddf8853bb2d551b")

        val sealed = aesGcm(true, key, nonce, aad, pt)
        assertContentEquals(expectedCt + expectedTag, sealed)

        val opened = aesGcm(false, key, nonce, aad, sealed)
        assertContentEquals(pt, opened)
    }

    @Test
    fun aes256GcmNistTestCase17NonStandardNonce() {
        val key = hexToBytes("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308")
        val nonce = hexToBytes("cafebabefacedbad")
        val aad = hexToBytes("feedfacedeadbeeffeedfacedeadbeefabaddad2")
        val pt = hexToBytes(
            "d9313225f88406e5a55909c5aff5269a" +
                "86a7a9531534f7da2e4c303d8a318a72" +
                "1c3c0c95956809532fcf0e2449a6b525" +
                "b16aedf5aa0de657ba637b39",
        )
        val expectedCt = hexToBytes(
            "c3762df1ca787d32ae47c13bf19844cb" +
                "af1ae14d0b976afac52ff7d79bba9de0" +
                "feb582d33934a4f0954cc2363bc73f78" +
                "62ac430e64abe499f47c9b1f",
        )
        val expectedTag = hexToBytes("3a337dbf46a792c45e454913fe2ea8f2")

        val sealed = aesGcm(true, key, nonce, aad, pt)
        assertContentEquals(expectedCt + expectedTag, sealed)

        val opened = aesGcm(false, key, nonce, aad, sealed)
        assertContentEquals(pt, opened)
    }

    @Test
    fun aesGcmRoundTripsAndTamperDetection() {
        val key = secureRandomBytes(32)
        val nonce = secureRandomBytes(12)
        val aad = "slate-aad".encodeToByteArray()

        for (size in listOf(0, 1, 15, 16, 17, 100, 1024)) {
            val pt = ByteArray(size) { (it * 31 + 7).toByte() }
            val sealedNoAad = aesGcm(true, key, nonce, null, pt)
            assertContentEquals(pt, aesGcm(false, key, nonce, null, sealedNoAad))

            val sealedWithAad = aesGcm(true, key, nonce, aad, pt)
            assertContentEquals(pt, aesGcm(false, key, nonce, aad, sealedWithAad))
        }

        val sample = "hello slate gcm tamper test".encodeToByteArray()
        val sealed = aesGcm(true, key, nonce, aad, sample)

        // Tamper ciphertext byte
        val badCt = sealed.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFails { aesGcm(false, key, nonce, aad, badCt) }

        // Tamper tag byte
        val badTag = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFails { aesGcm(false, key, nonce, aad, badTag) }

        // Tamper AAD
        assertFails { aesGcm(false, key, nonce, "wrong-aad".encodeToByteArray(), sealed) }
        assertFails { aesGcm(false, key, nonce, null, sealed) }

        // Too short ciphertext
        assertFails { aesGcm(false, key, nonce, aad, ByteArray(15)) }
    }

    // ---- CloudCrypto seal/open ----

    @Test
    fun cloudCryptoSealAndOpenRoundTrip() {
        val secret = secureRandomBytes(32)
        val keys = CloudCrypto.HouseholdKeys(secret)
        val payload = JSONObject().put("title", "Dune").put("pos", 12345L)
        val recordId = keys.recordId("watch", "MOVIE:tmdb:438631")

        val sealed = keys.seal("watch", recordId, 1700000000000L, false, payload)
        val opened = keys.open("watch", recordId, 1700000000000L, false, sealed)
        assertNotNull(opened)
        assertEquals("Dune", opened.getString("title"))
        assertEquals(12345L, opened.getLong("pos"))

        // Moved, re-dated, wrong deleted flag, or wrong key must fail
        assertNull(keys.open("other", recordId, 1700000000000L, false, sealed))
        assertNull(keys.open("watch", recordId, 1700000000001L, false, sealed))
        assertNull(keys.open("watch", recordId, 1700000000000L, true, sealed))
        assertNull(CloudCrypto.HouseholdKeys(secureRandomBytes(32)).open("watch", recordId, 1700000000000L, false, sealed))
    }

    // ---- P-256 ECDH & unwrapSecret ----

    @Test
    fun p256EcdhSymmetryAndUnwrapSecret() {
        val device = newP256KeyPair()
        val page = newP256KeyPair()

        assertEquals(65, device.publicPoint.size)
        assertEquals(0x04.toByte(), device.publicPoint[0])
        assertEquals(65, page.publicPoint.size)
        assertEquals(0x04.toByte(), page.publicPoint[0])

        val sharedDevice = ecdhP256(device, page.publicPoint)
        val sharedPage = ecdhP256(page, device.publicPoint)
        assertEquals(32, sharedDevice.size)
        assertContentEquals(sharedDevice, sharedPage)

        // Full CloudCrypto.unwrapSecret round-trip
        val householdSecret = secureRandomBytes(32)
        val code = "ABCD1234"
        val nonce = secureRandomBytes(12)
        val salt = CloudCrypto.sha256(device.publicPoint + page.publicPoint)
        val wrapKey = CloudCrypto.hkdf(sharedPage, "slate-link-v1", salt)
        val ciphertext = aesGcm(true, wrapKey, nonce, code.encodeToByteArray(), householdSecret)
        val wrapped = page.publicPoint + nonce + ciphertext

        val unwrapped = CloudCrypto.unwrapSecret(device, code, wrapped)
        assertContentEquals(householdSecret, unwrapped)

        // Wrong code fails tag check
        assertFails { CloudCrypto.unwrapSecret(device, "WRONGCODE", wrapped) }
    }

    // ---- ES256 & Entitlement.verify ----

    @Test
    fun verifyEs256AndEntitlement() {
        val spkiHex = "3059301306072a8648ce3d020106082a8648ce3d03010703420004" +
            "c32e8c973cd60a9e115608289eaee159f941ae9a6fdf12b238a83318ef04c51a" +
            "72f93c7cd68de9476f0f974923cc51320a5e47fc142b29c0995d45761f7954e5"
        val spki = hexToBytes(spkiHex)
        val msg = hexToBytes("736c6174652d65733235362d746573742d6d657373616765")
        val sig = hexToBytes(
            "d92e3e132e9449f8a2dbf6d4dd84ae3a4b58d61c2b4e7c771cb5ca10d093d113" +
                "fdd1181daea94d1a7e2c5ecf0423d65f2f5894d9de7fcb099e619333ad61e915",
        )

        assertTrue(verifyEs256(spki, msg, sig))

        val badMsg = msg.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(verifyEs256(spki, badMsg, sig))

        val badSig = sig.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(verifyEs256(spki, msg, badSig))

        val testSpkiB64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwy6MlzzWCp4RVggonq7hWflBrppv3xKyOKgzGO8ExRpy-Tx81o3pR28Pl0kjzFEyCl5H_BQrKcCZXUV2H3lU5Q"
        val jwt =
            "eyJhbGciOiAiRVMyNTYiLCAia2lkIjogInRlc3QtMSJ9." +
                "eyJ2IjogMSwgInN1YiI6ICJhY2N0LTEiLCAiZGV2IjogImRldi0xIiwgInBsYW4iOiAicHJlbWl1bSIsICJtYXhfZGV2aWNlcyI6IDUsICJtYXhfcGxheWxpc3RzIjogMCwgInByZW1pdW1fdW50aWwiOiAwLCAiaWF0IjogMTAwMCwgImV4cCI6IDk5OTk5OTk5OTl9." +
                "1tf-ZdYKp1C9l62C0bNM_KB4qK0qCJ7wwEjdLh9kVoZ-i-a575n6nBgUcwuYs3YOhqTT9sCY5Ln8Unx-iOm85A"
        val keys = mapOf("test-1" to testSpkiB64)

        val valid = Entitlement.verify(jwt, keys, "dev-1", 2000L)
        assertNotNull(valid)
        assertTrue(valid.premium)
        assertEquals("acct-1", valid.accountId)

        // Wrong device
        assertNull(Entitlement.verify(jwt, keys, "other-dev", 2000L))
        // Expired
        assertNull(Entitlement.verify(jwt, keys, "dev-1", 9999999999L))
        // Tampered signature
        val tamperedJwt = jwt.dropLast(2) + if (jwt.endsWith("A")) "B" else "AA"
        assertNull(Entitlement.verify(tamperedJwt, keys, "dev-1", 2000L))
    }
}
