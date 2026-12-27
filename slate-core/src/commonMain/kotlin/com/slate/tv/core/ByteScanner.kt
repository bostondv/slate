package com.slate.tv.core

import kotlinx.io.Source

/** Buffered bytes with one byte of lookahead, for the pull parsers. UTF-8 is decoded per token. */
internal class ByteScanner(private val source: Source) {
    private val buffer = ByteArray(16 * 1024)
    private var position = 0
    private var limit = 0
    private var token = ByteArray(256)
    private var tokenSize = 0

    /** The next byte without taking it, or -1 at the end. */
    fun peek(): Int {
        while (position == limit) {
            val read = source.readAtMostTo(buffer, 0, buffer.size)
            if (read < 0) return -1
            position = 0
            limit = read
        }
        return buffer[position].toInt() and 0xFF
    }

    fun read(): Int = peek().also { if (it >= 0) position++ }

    fun skipBom() {
        if (peek() == 0xEF) repeat(3) { read() }
    }

    fun begin() {
        tokenSize = 0
    }

    fun add(byte: Int) {
        if (tokenSize == token.size) token = token.copyOf(tokenSize * 2)
        token[tokenSize++] = byte.toByte()
    }

    fun add(text: String) = text.encodeToByteArray().forEach { add(it.toInt()) }

    fun endsWith(text: String): Boolean =
        tokenSize >= text.length && text.indices.all { token[tokenSize - text.length + it] == text[it].code.toByte() }

    fun take(dropLast: Int = 0): String = token.decodeToString(0, tokenSize - dropLast)

    fun close() = source.close()
}
