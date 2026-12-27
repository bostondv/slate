package com.slate.tv.data.cloud

import com.slate.tv.core.EcKeyPair
import com.slate.tv.core.JSONObject
import com.slate.tv.core.aesGcm
import com.slate.tv.core.ecdhP256
import com.slate.tv.core.gunzip
import com.slate.tv.core.gzip
import com.slate.tv.core.hmacSha256
import com.slate.tv.core.newP256KeyPair
import com.slate.tv.core.pbkdf2Sha256
import com.slate.tv.core.secureRandomBytes
import com.slate.tv.core.toHex
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** The cryptography in server/PROTOCOL.md, checked against its test vectors. */
object CloudCrypto {
    private const val SEPARATOR = "\u001f"

    @OptIn(ExperimentalEncodingApi::class)
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    @OptIn(ExperimentalEncodingApi::class)
    fun b64(bytes: ByteArray): String = base64.encode(bytes)

    @OptIn(ExperimentalEncodingApi::class)
    fun unb64(text: String): ByteArray = base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(text)

    fun hex(bytes: ByteArray) = bytes.toHex()
    fun join(vararg parts: String) = parts.joinToString(SEPARATOR)
    fun sha256(bytes: ByteArray): ByteArray = com.slate.tv.core.sha256(bytes)
    fun randomBytes(count: Int) = secureRandomBytes(count)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray = hmacSha256(key, data)

    /** HKDF-SHA256 with one output block, which is all the protocol needs. */
    fun hkdf(input: ByteArray, info: String, salt: ByteArray = ByteArray(32), length: Int = 32): ByteArray {
        require(length <= 32)
        val prk = hmac(salt, input)
        return hmac(prk, info.encodeToByteArray() + 1.toByte()).copyOf(length)
    }

    /** Keys derived from the household secret H. */
    class HouseholdKeys(secret: ByteArray) {
        val encryption = hkdf(secret, "slate-sync-enc-v1")
        val identity = hkdf(secret, "slate-sync-id-v1")
        val keyId = b64(hkdf(secret, "slate-key-id-v1", length = 8))

        fun recordId(collection: String, plainKey: String): String =
            b64(hmac(identity, join(collection, plainKey).encodeToByteArray()).copyOf(16))

        fun aad(collection: String, recordId: String, updatedAt: Long, deleted: Boolean) =
            "$collection|$recordId|$updatedAt|${if (deleted) 1 else 0}".encodeToByteArray()

        fun seal(
            collection: String,
            recordId: String,
            updatedAt: Long,
            deleted: Boolean,
            json: JSONObject,
            nonce: ByteArray = randomBytes(12),
            gzipped: ByteArray = gzip(json.toString().encodeToByteArray()),
        ): String {
            val sealed = aesGcm(true, encryption, nonce, aad(collection, recordId, updatedAt, deleted), gzipped)
            return b64(byteArrayOf(1) + nonce + sealed)
        }

        /** Null when the record was not sealed with this secret, or was moved, re-dated or altered. */
        fun open(collection: String, recordId: String, updatedAt: Long, deleted: Boolean, body: String): JSONObject? =
            runCatching {
                val bytes = unb64(body)
                require(bytes[0] == 1.toByte())
                val plain = aesGcm(
                    false,
                    encryption,
                    bytes.copyOfRange(1, 13),
                    aad(collection, recordId, updatedAt, deleted),
                    bytes.copyOfRange(13, bytes.size),
                )
                JSONObject(Buffer().apply { write(plain) }.gunzip().readByteArray().decodeToString())
            }.getOrNull()
    }

    // ---- Linking

    fun newKeyPair(): EcKeyPair = newP256KeyPair()

    fun checkNumber(publicKey: ByteArray): String {
        val first = sha256(publicKey).copyOf(4).fold(0L) { total, byte -> (total shl 8) or (byte.toLong() and 0xFF) }
        return (first % 1_000_000).toString().padStart(6, '0')
    }

    /** Recovers H from what the phone page sealed for this TV. */
    fun unwrapSecret(tv: EcKeyPair, code: String, wrapped: ByteArray): ByteArray {
        val pagePublic = wrapped.copyOfRange(0, 65)
        val salt = sha256(tv.publicPoint + pagePublic)
        val key = hkdf(ecdhP256(tv, pagePublic), "slate-link-v1", salt)
        return aesGcm(
            false,
            key,
            wrapped.copyOfRange(65, 77),
            code.encodeToByteArray(),
            wrapped.copyOfRange(77, wrapped.size),
        )
    }

    // ---- Playlist identities

    fun normaliseHost(address: String): String {
        var text = address.trim()
        if ("://" !in text) text = "http://$text"
        val authority = text.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').lowercase()
        val portCut = authority.lastIndexOf(':').takeIf { it > authority.lastIndexOf(']') } ?: -1
        val host = (if (portCut < 0) authority else authority.substring(0, portCut)).trimEnd('.')
        val port = if (portCut < 0) "" else authority.substring(portCut + 1)
        return if (port.isEmpty() || port == "80" || port == "443") host else "$host:$port"
    }

    fun mergeId(type: String, address: String, username: String): String =
        hex(sha256(join(type, normaliseHost(address), username).encodeToByteArray()))

    fun playlistTag(input: String): ByteArray =
        pbkdf2Sha256(input, "slate-free-tier-v1".encodeToByteArray(), 100_000, 32)

    fun deviceTag(playlistTag: ByteArray, androidId: String): ByteArray =
        sha256("slate-device-v1".encodeToByteArray() + playlistTag + androidId.encodeToByteArray())
}
