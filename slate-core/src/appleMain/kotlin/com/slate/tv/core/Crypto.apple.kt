@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.slate.tv.core

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CCKeyDerivationPBKDF
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.CoreCrypto.kCCPBKDF2
import platform.CoreCrypto.kCCPRFHmacAlgSHA256
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

// AES-GCM and P-256 need CryptoKit through a Swift bridge, which arrives with the Apple app.

/** A pinned array cannot be empty at its first element. */
private fun ByteArray.orOne() = if (isEmpty()) ByteArray(1) else this

actual fun sha256(bytes: ByteArray): ByteArray {
    val out = ByteArray(32)
    bytes.orOne().usePinned { data ->
        out.usePinned { CC_SHA256(data.addressOf(0), bytes.size.convert(), it.addressOf(0).reinterpret()) }
    }
    return out
}

actual fun md5(bytes: ByteArray): ByteArray {
    val out = ByteArray(16)
    bytes.orOne().usePinned { data ->
        out.usePinned { CC_MD5(data.addressOf(0), bytes.size.convert(), it.addressOf(0).reinterpret()) }
    }
    return out
}

actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val out = ByteArray(32)
    key.orOne().usePinned { k ->
        data.orOne().usePinned { d ->
            out.usePinned {
                CCHmac(kCCHmacAlgSHA256, k.addressOf(0), key.size.convert(), d.addressOf(0), data.size.convert(), it.addressOf(0))
            }
        }
    }
    return out
}

actual fun pbkdf2Sha256(password: String, salt: ByteArray, iterations: Int, length: Int): ByteArray {
    val out = ByteArray(length)
    salt.usePinned { s ->
        out.usePinned {
            val status = CCKeyDerivationPBKDF(
                kCCPBKDF2, password, password.encodeToByteArray().size.convert(), s.addressOf(0).reinterpret(),
                salt.size.convert(), kCCPRFHmacAlgSHA256, iterations.convert(), it.addressOf(0).reinterpret(), length.convert(),
            )
            check(status == 0) { "Key derivation failed" }
        }
    }
    return out
}

actual fun secureRandomBytes(count: Int): ByteArray {
    val out = ByteArray(count)
    if (count > 0) out.usePinned { check(SecRandomCopyBytes(kSecRandomDefault, count.convert(), it.addressOf(0)) == errSecSuccess) }
    return out
}

actual fun aesGcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray?, data: ByteArray): ByteArray =
    throw NotImplementedError("AES-GCM is not available on Apple yet")

actual fun newP256KeyPair(): EcKeyPair = throw NotImplementedError("P-256 is not available on Apple yet")

actual fun ecdhP256(pair: EcKeyPair, peerPoint: ByteArray): ByteArray =
    throw NotImplementedError("P-256 is not available on Apple yet")

actual fun verifyEs256(spki: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
    throw NotImplementedError("P-256 is not available on Apple yet")
