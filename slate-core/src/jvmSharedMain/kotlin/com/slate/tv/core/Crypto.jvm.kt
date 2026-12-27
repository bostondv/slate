package com.slate.tv.core

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()

actual fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

actual fun md5(bytes: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(bytes)

actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

actual fun pbkdf2Sha256(password: String, salt: ByteArray, iterations: Int, length: Int): ByteArray {
    val chars = password.toCharArray()
    val spec = PBEKeySpec(chars, salt, iterations, length * 8)
    return try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally {
        spec.clearPassword()
        chars.fill('\u0000')
    }
}

actual fun secureRandomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

actual fun aesGcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray?, data: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    val mode = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
    cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
    if (aad != null) cipher.updateAAD(aad)
    return cipher.doFinal(data)
}

actual fun newP256KeyPair(): EcKeyPair {
    val pair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"), random)
        generateKeyPair()
    }
    val point = (pair.public as ECPublicKey).w
    return EcKeyPair(byteArrayOf(4) + fixed(point.affineX) + fixed(point.affineY), pair.private)
}

private fun fixed(value: BigInteger): ByteArray {
    val bytes = value.toByteArray()
    return if (bytes.size >= 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else ByteArray(32 - bytes.size) + bytes
}

private fun publicKey(point: ByteArray): PublicKey {
    require(point.size == 65 && point[0] == 4.toByte())
    val parameters = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
    val spec = ECPublicKeySpec(
        ECPoint(BigInteger(1, point.copyOfRange(1, 33)), BigInteger(1, point.copyOfRange(33, 65))),
        parameters.getParameterSpec(ECParameterSpec::class.java),
    )
    return KeyFactory.getInstance("EC").generatePublic(spec)
}

actual fun ecdhP256(pair: EcKeyPair, peerPoint: ByteArray): ByteArray =
    KeyAgreement.getInstance("ECDH").run {
        init(pair.privateKey as PrivateKey)
        doPhase(publicKey(peerPoint), true)
        generateSecret()
    }

actual fun verifyEs256(spki: ByteArray, data: ByteArray, signature: ByteArray): Boolean {
    require(signature.size == 64)
    // JWS carries r and s as two 32-byte numbers; Java wants them as a DER sequence
    fun integer(bytes: ByteArray): ByteArray {
        val number = BigInteger(1, bytes).toByteArray()
        return byteArrayOf(2, number.size.toByte()) + number
    }
    val body = integer(signature.copyOfRange(0, 32)) + integer(signature.copyOfRange(32, 64))
    return Signature.getInstance("SHA256withECDSA").run {
        initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki)))
        update(data)
        verify(byteArrayOf(0x30, body.size.toByte()) + body)
    }
}
