package com.slate.tv.core

/** A P-256 key pair: the 65-byte uncompressed public point and the platform's private key. */
class EcKeyPair(val publicPoint: ByteArray, val privateKey: Any)

expect fun sha256(bytes: ByteArray): ByteArray
expect fun md5(bytes: ByteArray): ByteArray
expect fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray
expect fun pbkdf2Sha256(password: String, salt: ByteArray, iterations: Int, length: Int): ByteArray
expect fun secureRandomBytes(count: Int): ByteArray

/** AES-GCM with a 128-bit tag appended to the ciphertext. Throws when the input was altered. */
expect fun aesGcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray?, data: ByteArray): ByteArray

expect fun newP256KeyPair(): EcKeyPair
expect fun ecdhP256(pair: EcKeyPair, peerPoint: ByteArray): ByteArray

/** ES256: [signature] is r and s as two 32-byte numbers, [spki] the DER public key. */
expect fun verifyEs256(spki: ByteArray, data: ByteArray, signature: ByteArray): Boolean

fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
