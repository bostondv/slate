package com.slate.tv.data.cloud

import com.slate.tv.core.JSONObject
import com.slate.tv.core.verifyEs256
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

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
            val headerJson = JSONObject(CloudCrypto.unb64(header).decodeToString())
            require(headerJson.getString("alg") == "ES256")
            val key = publicKey(keys.getValue(headerJson.getString("kid")))
            val signed = "$header.$payload".encodeToByteArray()
            require(verifyEs256(key, signed, CloudCrypto.unb64(signature)))
            val json = JSONObject(CloudCrypto.unb64(payload).decodeToString())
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

        @OptIn(ExperimentalEncodingApi::class)
        private fun publicKey(spki: String): ByteArray =
            // The key files mix the two base64 alphabets; accept either
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
                .decode(spki.replace('-', '+').replace('_', '/').trimEnd('='))
    }
}
