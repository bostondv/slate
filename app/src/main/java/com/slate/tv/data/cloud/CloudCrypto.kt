package com.slate.tv.data.cloud

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The cryptography in server/PROTOCOL.md, checked against its test vectors. */
object CloudCrypto {
    private const val SEPARATOR = "\u001f"
    private val random = SecureRandom()

    fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun unb64(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    fun join(vararg parts: String) = parts.joinToString(SEPARATOR)
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    fun randomBytes(count: Int) = ByteArray(count).also { random.nextBytes(it) }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    /** HKDF-SHA256 with one output block, which is all the protocol needs. */
    fun hkdf(input: ByteArray, info: String, salt: ByteArray = ByteArray(32), length: Int = 32): ByteArray {
        require(length <= 32)
        val prk = hmac(salt, input)
        return hmac(prk, info.toByteArray() + 1.toByte()).copyOf(length)
    }

    /** Keys derived from the household secret H. */
    class HouseholdKeys(secret: ByteArray) {
        val encryption = hkdf(secret, "slate-sync-enc-v1")
        val identity = hkdf(secret, "slate-sync-id-v1")
        val keyId = b64(hkdf(secret, "slate-key-id-v1", length = 8))

        fun recordId(collection: String, plainKey: String): String =
            b64(hmac(identity, join(collection, plainKey).toByteArray()).copyOf(16))

        fun aad(collection: String, recordId: String, updatedAt: Long, deleted: Boolean) =
            "$collection|$recordId|$updatedAt|${if (deleted) 1 else 0}".toByteArray()

        fun seal(
            collection: String,
            recordId: String,
            updatedAt: Long,
            deleted: Boolean,
            json: JSONObject,
            nonce: ByteArray = randomBytes(12),
            gzipped: ByteArray = gzip(json.toString().toByteArray()),
        ): String {
            val sealed = gcm(Cipher.ENCRYPT_MODE, encryption, nonce, aad(collection, recordId, updatedAt, deleted), gzipped)
            return b64(byteArrayOf(1) + nonce + sealed)
        }

        /** Null when the record was not sealed with this secret, or was moved, re-dated or altered. */
        fun open(collection: String, recordId: String, updatedAt: Long, deleted: Boolean, body: String): JSONObject? =
            runCatching {
                val bytes = unb64(body)
                require(bytes[0] == 1.toByte())
                val plain = gcm(
                    Cipher.DECRYPT_MODE,
                    encryption,
                    bytes.copyOfRange(1, 13),
                    aad(collection, recordId, updatedAt, deleted),
                    bytes.copyOfRange(13, bytes.size),
                )
                JSONObject(String(GZIPInputStream(plain.inputStream()).readBytes()))
            }.getOrNull()
    }

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(data)
    }

    fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    // ---- Linking

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"), random)
            generateKeyPair()
        }

    /** The 65-byte uncompressed point. */
    fun encodePublicKey(key: PublicKey): ByteArray {
        val point = (key as ECPublicKey).w
        return byteArrayOf(4) + fixed(point.affineX) + fixed(point.affineY)
    }

    fun decodePublicKey(point: ByteArray): PublicKey {
        require(point.size == 65 && point[0] == 4.toByte())
        val parameters = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
        val spec = ECPublicKeySpec(
            ECPoint(BigInteger(1, point.copyOfRange(1, 33)), BigInteger(1, point.copyOfRange(33, 65))),
            parameters.getParameterSpec(ECParameterSpec::class.java),
        )
        return KeyFactory.getInstance("EC").generatePublic(spec)
    }

    private fun fixed(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size >= 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else ByteArray(32 - bytes.size) + bytes
    }

    fun checkNumber(publicKey: ByteArray): String {
        val first = BigInteger(1, sha256(publicKey).copyOf(4)).toLong()
        return "%06d".format(first % 1_000_000)
    }

    /** Recovers H from what the phone page sealed for this TV. */
    fun unwrapSecret(tv: KeyPair, code: String, wrapped: ByteArray): ByteArray {
        val pagePublic = wrapped.copyOfRange(0, 65)
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(tv.private)
        agreement.doPhase(decodePublicKey(pagePublic), true)
        val salt = sha256(encodePublicKey(tv.public) + pagePublic)
        val key = hkdf(agreement.generateSecret(), "slate-link-v1", salt)
        return gcm(Cipher.DECRYPT_MODE, key, wrapped.copyOfRange(65, 77), code.toByteArray(), wrapped.copyOfRange(77, wrapped.size))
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
        hex(sha256(join(type, normaliseHost(address), username).toByteArray()))

    fun playlistTag(input: String): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(input.toCharArray(), "slate-free-tier-v1".toByteArray(), 100_000, 256))
            .encoded

    fun deviceTag(playlistTag: ByteArray, androidId: String): ByteArray =
        sha256("slate-device-v1".toByteArray() + playlistTag + androidId.toByteArray())
}
