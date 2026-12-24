package com.slate.tv.data.cloud

import org.json.JSONObject
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** What the server says this TV is allowed, signed so it can be trusted offline until [expiresAt]. */
data class Entitlement(
    val accountId: String,
    val deviceId: String,
    val premium: Boolean,
    val maxDevices: Int,
    /** 0 means no limit. */
    val maxPlaylists: Int,
    /** 0 for lifetime (and on the free plan). */
    val premiumUntil: Long,
    val issuedAt: Long,
    val expiresAt: Long,
) {
    companion object {
        /**
         * Null unless [token] is an ES256 JWS signed by a key in [keys] (kid to base64 SPKI), made for
         * [deviceId] and not yet expired at [now].
         */
        fun verify(token: String, keys: Map<String, String>, deviceId: String, now: Long): Entitlement? = runCatching {
            val (header, payload, signature) = token.split('.')
            val headerJson = JSONObject(String(CloudCrypto.unb64(header)))
            require(headerJson.getString("alg") == "ES256")
            val key = publicKey(keys.getValue(headerJson.getString("kid")))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(key)
            verifier.update("$header.$payload".toByteArray())
            require(verifier.verify(toDer(CloudCrypto.unb64(signature))))
            val json = JSONObject(String(CloudCrypto.unb64(payload)))
            require(json.getInt("v") == 1 && json.getString("dev") == deviceId && json.getLong("exp") > now)
            Entitlement(
                accountId = json.getString("sub"),
                deviceId = deviceId,
                premium = json.getString("plan") == "premium",
                maxDevices = json.getInt("max_devices"),
                maxPlaylists = json.getInt("max_playlists"),
                premiumUntil = json.optLong("premium_until", 0L),
                issuedAt = json.getLong("iat"),
                expiresAt = json.getLong("exp"),
            )
        }.getOrNull()

        private fun publicKey(spki: String): PublicKey {
            // The key files mix the two base64 alphabets; accept either
            val bytes = Base64.getDecoder().decode(spki.replace('-', '+').replace('_', '/').trimEnd('='))
            return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
        }

        /** JWS carries r and s as two 32-byte numbers; Java wants them as a DER sequence. */
        private fun toDer(raw: ByteArray): ByteArray {
            require(raw.size == 64)
            fun integer(bytes: ByteArray): ByteArray {
                val number = java.math.BigInteger(1, bytes).toByteArray()
                return byteArrayOf(2, number.size.toByte()) + number
            }
            val body = integer(raw.copyOfRange(0, 32)) + integer(raw.copyOfRange(32, 64))
            return byteArrayOf(0x30, body.size.toByte()) + body
        }
    }
}
