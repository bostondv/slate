package com.slate.tv.data.cloud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec

/** server/test-vectors.json, copied to test resources. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CloudVectorsTest {
    private val vectors = JSONObject(javaClass.classLoader!!.getResource("cloud-test-vectors.json")!!.readText())

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun each(name: String, block: (JSONObject) -> Unit) {
        val array = vectors.getJSONArray(name)
        for (i in 0 until array.length()) block(array.getJSONObject(i))
    }

    @Test
    fun `keys, record ids and record bodies match`() {
        val hkdf = vectors.getJSONObject("hkdf")
        val keys = CloudCrypto.HouseholdKeys(hex(hkdf.getString("household_secret_hex")))
        assertEquals(hkdf.getString("k_enc_hex"), CloudCrypto.hex(keys.encryption))
        assertEquals(hkdf.getString("k_id_hex"), CloudCrypto.hex(keys.identity))
        assertEquals(hkdf.getString("key_id"), keys.keyId)
        val id = vectors.getJSONObject("record_id")
        assertEquals(id.getString("record_id"), keys.recordId(id.getString("collection"), id.getString("plain_key")))
        each("record_body") {
            val collection = it.getString("collection")
            val record = it.getString("record_id")
            val at = it.getLong("updated_at")
            val deleted = it.getBoolean("deleted")
            val body = keys.seal(
                collection, record, at, deleted, JSONObject(it.getString("json")),
                nonce = CloudCrypto.unb64(it.getString("nonce")),
                gzipped = CloudCrypto.unb64(it.getString("gzip")),
            )
            assertEquals(it.getString("body"), body)
            assertEquals(
                JSONObject(it.getString("json")).getString("k"),
                keys.open(collection, record, at, deleted, body)!!.getString("k"),
            )
            assertNull("re-dated", keys.open(collection, record, at + 1, deleted, body))
        }
    }

    @Test
    fun `linking matches`() {
        each("check_number") {
            assertEquals(it.getString("check_number"), CloudCrypto.checkNumber(CloudCrypto.unb64(it.getString("public_key"))))
        }
        val wrap = vectors.getJSONObject("link_wrap")
        val parameters = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
        val private = KeyFactory.getInstance("EC").generatePrivate(
            ECPrivateKeySpec(
                BigInteger(1, CloudCrypto.unb64(wrap.getJSONObject("tv_private_key_jwk").getString("d"))),
                parameters.getParameterSpec(ECParameterSpec::class.java),
            ),
        )
        val pair = KeyPair(CloudCrypto.decodePublicKey(CloudCrypto.unb64(wrap.getString("tv_public_key"))), private)
        val secret = CloudCrypto.unwrapSecret(pair, wrap.getString("code"), CloudCrypto.unb64(wrap.getString("wrapped")))
        assertEquals(wrap.getString("household_secret_hex"), CloudCrypto.hex(secret))
    }

    @Test
    fun `hosts, playlist tags and merge ids match`() {
        each("host_normalisation") {
            assertEquals(it.getString("host"), CloudCrypto.normaliseHost(it.getString("input")))
        }
        each("playlist_tag") {
            assertEquals(it.getString("playlist_tag"), CloudCrypto.b64(CloudCrypto.playlistTag(it.getString("input"))))
        }
        val device = vectors.getJSONObject("device_tag")
        assertEquals(
            device.getString("device_tag"),
            CloudCrypto.b64(
                CloudCrypto.deviceTag(CloudCrypto.unb64(device.getString("playlist_tag")), device.getString("android_id")),
            ),
        )
        val merge = vectors.getJSONObject("playlist_merge_id")
        assertEquals(
            merge.getString("merge_id_hex"),
            CloudCrypto.mergeId(merge.getString("type"), merge.getString("host"), merge.getString("username")),
        )
    }

    @Test
    fun `an entitlement verifies only for its device, before expiry, with a known key`() {
        val vector = vectors.getJSONObject("entitlement")
        val key = vector.getJSONObject("public_key")
        val keys = mapOf(key.getString("kid") to key.getString("spki"))
        val token = vector.getString("token")
        val payload = vector.getJSONObject("payload")
        val now = payload.getLong("iat") + 1
        val entitlement = Entitlement.verify(token, keys, "dev_test", now)!!
        assertEquals(true, entitlement.premium)
        assertEquals(5, entitlement.maxDevices)
        assertNotNull(entitlement)
        assertNull(Entitlement.verify(token, keys, "someone-else", now))
        assertNull(Entitlement.verify(token, keys, "dev_test", payload.getLong("exp")))
        assertNull(Entitlement.verify(token, emptyMap(), "dev_test", now))
        assertNull(Entitlement.verify(token.dropLast(4) + "AAAA", keys, "dev_test", now))
    }
}
