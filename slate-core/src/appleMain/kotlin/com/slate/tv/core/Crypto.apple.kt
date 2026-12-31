@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.slate.tv.core

import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCryptorCreate
import platform.CoreCrypto.CCCryptorRefVar
import platform.CoreCrypto.CCCryptorRelease
import platform.CoreCrypto.CCCryptorUpdate
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CCKeyDerivationPBKDF
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCPBKDF2
import platform.CoreCrypto.kCCPRFHmacAlgSHA256
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFErrorCopyDescription
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Security.SecKeyCopyExternalRepresentation
import platform.Security.SecKeyCopyKeyExchangeResult
import platform.Security.SecKeyCopyPublicKey
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyRef
import platform.Security.SecKeyVerifySignature
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecKeyAlgorithmECDHKeyExchangeStandard
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA256
import platform.Security.kSecRandomDefault
import platform.posix.memcpy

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
    salt.orOne().usePinned { s ->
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

// ---- AES-GCM (NIST SP 800-38D, 128-bit tag) using CoreCrypto AES-ECB block primitive ----

private const val GCM_BLOCK = 16
private const val GCM_TAG = 16
private const val GCM_R_HI = 0xE100000000000000UL

actual fun aesGcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray?, data: ByteArray): ByteArray {
    require(key.size == 16 || key.size == 24 || key.size == 32) { "Invalid AES key size: ${key.size}" }
    require(nonce.isNotEmpty()) { "AES-GCM nonce must not be empty" }
    if (!encrypt) {
        require(data.size >= GCM_TAG) { "AES-GCM ciphertext too short" }
    }

    return memScoped {
        val cryptorVar = alloc<CCCryptorRefVar>()
        val status = key.usePinned { k ->
            CCCryptorCreate(
                kCCEncrypt,
                kCCAlgorithmAES,
                kCCOptionECBMode,
                k.addressOf(0),
                key.size.convert(),
                null,
                cryptorVar.ptr,
            )
        }
        check(status == kCCSuccess) { "AES cryptor initialization failed ($status)" }
        val cryptor = cryptorVar.value ?: error("AES cryptor is null")
        try {
            val outMoved = alloc<ULongVar>()
            fun encryptBlock(input: ByteArray, output: ByteArray) {
                val st = input.usePinned { src ->
                    output.usePinned { dst ->
                        CCCryptorUpdate(
                            cryptor,
                            src.addressOf(0),
                            GCM_BLOCK.convert(),
                            dst.addressOf(0),
                            GCM_BLOCK.convert(),
                            outMoved.ptr.reinterpret(),
                        )
                    }
                }
                check(st == kCCSuccess) { "AES block encryption failed ($st)" }
            }

            // H = AES_K(0^128)
            val h = ByteArray(GCM_BLOCK)
            encryptBlock(ByteArray(GCM_BLOCK), h)
            val hHi = h.readULongBE(0)
            val hLo = h.readULongBE(8)

            // J0
            val j0 = ByteArray(GCM_BLOCK)
            if (nonce.size == 12) {
                nonce.copyInto(j0, 0, 0, 12)
                j0[15] = 1
            } else {
                val acc = GhashState(hHi, hLo)
                acc.update(nonce)
                val lenBlock = ByteArray(GCM_BLOCK)
                lenBlock.writeULongBE(8, nonce.size.toULong() * 8UL)
                acc.updateBlock(lenBlock, 0)
                acc.writeTo(j0)
            }

            val icb = j0.copyOf()
            inc32(icb)

            val encJ0 = ByteArray(GCM_BLOCK)
            encryptBlock(j0, encJ0)

            val aadBytes = aad ?: ByteArray(0)
            if (encrypt) {
                val ciphertext = gctr(icb, data, ::encryptBlock)
                val tag = computeTag(hHi, hLo, aadBytes, ciphertext, encJ0)
                val out = ByteArray(ciphertext.size + GCM_TAG)
                ciphertext.copyInto(out, 0)
                tag.copyInto(out, ciphertext.size)
                out
            } else {
                val ctLen = data.size - GCM_TAG
                val ciphertext = data.copyOfRange(0, ctLen)
                val givenTag = data.copyOfRange(ctLen, data.size)
                val expectedTag = computeTag(hHi, hLo, aadBytes, ciphertext, encJ0)
                var diff = 0
                for (i in 0 until GCM_TAG) {
                    diff = diff or (expectedTag[i].toInt() xor givenTag[i].toInt())
                }
                if (diff != 0) {
                    throw IllegalArgumentException("AES-GCM authentication tag mismatch")
                }
                gctr(icb, ciphertext, ::encryptBlock)
            }
        } finally {
            CCCryptorRelease(cryptor)
        }
    }
}

private fun gctr(icb: ByteArray, input: ByteArray, encryptBlock: (ByteArray, ByteArray) -> Unit): ByteArray {
    if (input.isEmpty()) return ByteArray(0)
    val output = ByteArray(input.size)
    val cb = icb.copyOf()
    val stream = ByteArray(GCM_BLOCK)
    var offset = 0
    while (offset < input.size) {
        encryptBlock(cb, stream)
        val take = minOf(GCM_BLOCK, input.size - offset)
        for (i in 0 until take) {
            output[offset + i] = (input[offset + i].toInt() xor stream[i].toInt()).toByte()
        }
        offset += take
        inc32(cb)
    }
    return output
}

private fun inc32(block: ByteArray) {
    for (i in 15 downTo 12) {
        val next = (block[i].toInt() and 0xFF) + 1
        block[i] = next.toByte()
        if (next <= 0xFF) break
    }
}

private fun computeTag(
    hHi: ULong,
    hLo: ULong,
    aad: ByteArray,
    ciphertext: ByteArray,
    encJ0: ByteArray,
): ByteArray {
    val ghash = GhashState(hHi, hLo)
    ghash.update(aad)
    ghash.update(ciphertext)
    val lenBlock = ByteArray(GCM_BLOCK)
    lenBlock.writeULongBE(0, aad.size.toULong() * 8UL)
    lenBlock.writeULongBE(8, ciphertext.size.toULong() * 8UL)
    ghash.updateBlock(lenBlock, 0)
    val tag = ByteArray(GCM_BLOCK)
    ghash.writeTo(tag)
    for (i in 0 until GCM_BLOCK) {
        tag[i] = (tag[i].toInt() xor encJ0[i].toInt()).toByte()
    }
    return tag
}

private class GhashState(private val hHi: ULong, private val hLo: ULong) {
    private var yHi = 0UL
    private var yLo = 0UL

    fun update(data: ByteArray) {
        var offset = 0
        while (offset + GCM_BLOCK <= data.size) {
            updateBlock(data, offset)
            offset += GCM_BLOCK
        }
        val rem = data.size - offset
        if (rem > 0) {
            val padded = ByteArray(GCM_BLOCK)
            data.copyInto(padded, 0, offset, data.size)
            updateBlock(padded, 0)
        }
    }

    fun updateBlock(block: ByteArray, offset: Int) {
        val xHi = yHi xor block.readULongBE(offset)
        val xLo = yLo xor block.readULongBE(offset + 8)
        var zHi = 0UL
        var zLo = 0UL
        var vHi = hHi
        var vLo = hLo
        for (i in 0 until 128) {
            val bit = if (i < 64) (xHi shr (63 - i)) and 1UL else (xLo shr (127 - i)) and 1UL
            val mask = 0UL - bit
            zHi = zHi xor (vHi and mask)
            zLo = zLo xor (vLo and mask)
            val rMask = 0UL - (vLo and 1UL)
            vLo = (vLo shr 1) or (vHi shl 63)
            vHi = (vHi shr 1) xor (GCM_R_HI and rMask)
        }
        yHi = zHi
        yLo = zLo
    }

    fun writeTo(out: ByteArray) {
        out.writeULongBE(0, yHi)
        out.writeULongBE(8, yLo)
    }
}

private fun ByteArray.readULongBE(offset: Int): ULong {
    var result = 0UL
    for (i in 0 until 8) {
        result = (result shl 8) or (this[offset + i].toULong() and 0xFFUL)
    }
    return result
}

private fun ByteArray.writeULongBE(offset: Int, value: ULong) {
    for (i in 0 until 8) {
        this[offset + i] = ((value shr (56 - i * 8)) and 0xFFUL).toByte()
    }
}

// ---- P-256 ECDH & ES256 via Apple Security.framework ----

private val P256_SPKI_PREFIX = byteArrayOf(
    0x30, 0x59, 0x30, 0x13,
    0x06, 0x07, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01,
    0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07,
    0x03, 0x42, 0x00,
)

private fun ByteArray.toCFData(): CFDataRef {
    val src = orOne()
    return src.usePinned { pinned ->
        CFDataCreate(kCFAllocatorDefault, pinned.addressOf(0).reinterpret<UByteVar>(), size.convert())
            ?: error("Failed to allocate CFData")
    }
}

private fun CFDataRef.toByteArray(): ByteArray {
    val length = CFDataGetLength(this).toInt()
    if (length <= 0) return ByteArray(0)
    val out = ByteArray(length)
    val ptr = CFDataGetBytePtr(this) ?: return ByteArray(0)
    out.usePinned { dst ->
        memcpy(dst.addressOf(0), ptr, length.convert())
    }
    return out
}

private fun cfErrorMessage(errorVar: CFErrorRefVar): String {
    val err = errorVar.value ?: return "unknown Security error"
    val desc = CFErrorCopyDescription(err)
    val msg = if (desc != null) CFBridgingRelease(desc) as? String ?: "Security error" else "Security error"
    CFRelease(err)
    errorVar.value = null
    return msg
}

private fun makeIntNumber(value: Int): CFNumberRef = memScoped {
    val v = alloc<kotlinx.cinterop.IntVar>()
    v.value = value
    CFNumberCreate(kCFAllocatorDefault, kCFNumberIntType, v.ptr) ?: error("Failed to allocate CFNumber")
}

private fun importP256PublicKey(point: ByteArray): SecKeyRef? {
    if (point.size != 65 || point[0] != 0x04.toByte()) return null
    val data = point.toCFData()
    val sizeNum = makeIntNumber(256)
    val attrs = CFDictionaryCreateMutable(
        kCFAllocatorDefault,
        3,
        kCFTypeDictionaryKeyCallBacks.ptr,
        kCFTypeDictionaryValueCallBacks.ptr,
    ) ?: run {
        CFRelease(data)
        CFRelease(sizeNum)
        return null
    }
    try {
        CFDictionarySetValue(attrs, kSecAttrKeyType, kSecAttrKeyTypeECSECPrimeRandom)
        CFDictionarySetValue(attrs, kSecAttrKeyClass, kSecAttrKeyClassPublic)
        CFDictionarySetValue(attrs, kSecAttrKeySizeInBits, sizeNum)
        return memScoped {
            val error = alloc<CFErrorRefVar>()
            val key = SecKeyCreateWithData(data, attrs, error.ptr)
            if (error.value != null) {
                CFRelease(error.value)
                error.value = null
            }
            key
        }
    } finally {
        CFRelease(attrs)
        CFRelease(sizeNum)
        CFRelease(data)
    }
}

actual fun newP256KeyPair(): EcKeyPair {
    val sizeNum = makeIntNumber(256)
    val attrs = CFDictionaryCreateMutable(
        kCFAllocatorDefault,
        2,
        kCFTypeDictionaryKeyCallBacks.ptr,
        kCFTypeDictionaryValueCallBacks.ptr,
    ) ?: run {
        CFRelease(sizeNum)
        error("Failed to create key attributes dictionary")
    }
    try {
        CFDictionarySetValue(attrs, kSecAttrKeyType, kSecAttrKeyTypeECSECPrimeRandom)
        CFDictionarySetValue(attrs, kSecAttrKeySizeInBits, sizeNum)
        return memScoped {
            val error = alloc<CFErrorRefVar>()
            val privKey = SecKeyCreateRandomKey(attrs, error.ptr)
                ?: error("P-256 key generation failed: ${cfErrorMessage(error)}")
            val pubKey = SecKeyCopyPublicKey(privKey) ?: run {
                CFRelease(privKey)
                error("Failed to extract P-256 public key")
            }
            val pubData = try {
                SecKeyCopyExternalRepresentation(pubKey, error.ptr)
                    ?: error("Failed to export P-256 public key: ${cfErrorMessage(error)}")
            } finally {
                CFRelease(pubKey)
            }
            val point = try {
                pubData.toByteArray()
            } finally {
                CFRelease(pubData)
            }
            check(point.size == 65 && point[0] == 0x04.toByte()) { "Unexpected P-256 point size: ${point.size}" }
            EcKeyPair(point, privKey)
        }
    } finally {
        CFRelease(attrs)
        CFRelease(sizeNum)
    }
}

@Suppress("UNCHECKED_CAST")
actual fun ecdhP256(pair: EcKeyPair, peerPoint: ByteArray): ByteArray {
    require(peerPoint.size == 65 && peerPoint[0] == 0x04.toByte()) { "Invalid P-256 public point" }
    val privKey = pair.privateKey as SecKeyRef
    val peerKey = importP256PublicKey(peerPoint) ?: error("Failed to import peer P-256 public key")
    val params = CFDictionaryCreateMutable(
        kCFAllocatorDefault,
        0,
        kCFTypeDictionaryKeyCallBacks.ptr,
        kCFTypeDictionaryValueCallBacks.ptr,
    ) ?: run {
        CFRelease(peerKey)
        error("Failed to create ECDH parameters dictionary")
    }
    try {
        return memScoped {
            val error = alloc<CFErrorRefVar>()
            val shared = SecKeyCopyKeyExchangeResult(
                privKey,
                kSecKeyAlgorithmECDHKeyExchangeStandard,
                peerKey,
                params,
                error.ptr,
            ) ?: error("ECDH key exchange failed: ${cfErrorMessage(error)}")
            try {
                shared.toByteArray().also {
                    check(it.size == 32) { "Unexpected ECDH shared secret size: ${it.size}" }
                }
            } finally {
                CFRelease(shared)
            }
        }
    } finally {
        CFRelease(params)
        CFRelease(peerKey)
    }
}

actual fun verifyEs256(spki: ByteArray, data: ByteArray, signature: ByteArray): Boolean {
    if (signature.size != 64) return false
    if (spki.size != P256_SPKI_PREFIX.size + 65) return false
    for (i in P256_SPKI_PREFIX.indices) {
        if (spki[i] != P256_SPKI_PREFIX[i]) return false
    }
    val point = spki.copyOfRange(P256_SPKI_PREFIX.size, spki.size)
    val pubKey = importP256PublicKey(point) ?: return false
    val derSig = rawSignatureToDer(signature)
    val dataCF = data.toCFData()
    val sigCF = derSig.toCFData()
    return try {
        memScoped {
            val error = alloc<CFErrorRefVar>()
            val valid = SecKeyVerifySignature(
                pubKey,
                kSecKeyAlgorithmECDSASignatureMessageX962SHA256,
                dataCF,
                sigCF,
                error.ptr,
            )
            if (error.value != null) {
                CFRelease(error.value)
                error.value = null
            }
            valid
        }
    } finally {
        CFRelease(sigCF)
        CFRelease(dataCF)
        CFRelease(pubKey)
    }
}

private fun rawSignatureToDer(raw: ByteArray): ByteArray {
    val r = derInteger(raw.copyOfRange(0, 32))
    val s = derInteger(raw.copyOfRange(32, 64))
    val bodyLen = r.size + s.size
    val out = ByteArray(2 + bodyLen)
    out[0] = 0x30
    out[1] = bodyLen.toByte()
    r.copyInto(out, 2)
    s.copyInto(out, 2 + r.size)
    return out
}

private fun derInteger(bytes: ByteArray): ByteArray {
    var start = 0
    while (start < bytes.size - 1 && bytes[start] == 0.toByte()) start++
    val needsPad = (bytes[start].toInt() and 0x80) != 0
    val len = (bytes.size - start) + (if (needsPad) 1 else 0)
    val out = ByteArray(2 + len)
    out[0] = 0x02
    out[1] = len.toByte()
    var dst = 2
    if (needsPad) out[dst++] = 0x00
    bytes.copyInto(out, dst, start, bytes.size)
    return out
}
