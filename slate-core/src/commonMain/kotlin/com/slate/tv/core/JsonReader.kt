package com.slate.tv.core

import kotlinx.io.IOException
import kotlinx.io.Source

enum class JsonToken { BEGIN_ARRAY, END_ARRAY, BEGIN_OBJECT, END_OBJECT, NAME, STRING, NUMBER, BOOLEAN, NULL, END_DOCUMENT }

/**
 * A lenient streaming JSON reader with the shape of `android.util.JsonReader`, so catalogues of any size are
 * read without holding them in memory. A cut-off document throws.
 */
class JsonReader(source: Source) : AutoCloseable {
    private val input = ByteScanner(source).apply { skipBom() }

    /** For each open container, true when it is an object. */
    private val objects = ArrayList<Boolean>()
    private var expectName = false
    private var peeked: JsonToken? = null
    private var literal = ""

    fun peek(): JsonToken = peeked ?: scan().also { peeked = it }

    private fun nextSignificant(): Int {
        while (true) {
            val c = input.peek()
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == ','.code || c == ':'.code) {
                input.read()
            } else {
                return c
            }
        }
    }

    private fun scan(): JsonToken {
        val c = nextSignificant()
        if (c < 0) {
            if (objects.isNotEmpty()) throw IOException("Unexpected end of JSON")
            return JsonToken.END_DOCUMENT
        }
        if (c == '}'.code) return JsonToken.END_OBJECT
        if (c == ']'.code) return JsonToken.END_ARRAY
        if (expectName) return JsonToken.NAME
        return when (c) {
            '{'.code -> JsonToken.BEGIN_OBJECT
            '['.code -> JsonToken.BEGIN_ARRAY
            '"'.code, '\''.code -> JsonToken.STRING
            else -> {
                literal = readLiteral()
                when {
                    literal == "null" -> JsonToken.NULL
                    literal == "true" || literal == "false" -> JsonToken.BOOLEAN
                    literal.toDoubleOrNull() != null -> JsonToken.NUMBER
                    else -> JsonToken.STRING
                }
            }
        }
    }

    private fun readLiteral(): String {
        input.begin()
        while (true) {
            val c = input.peek()
            if (c <= ' '.code || c.toChar() in ",:{}[]\"") break
            input.add(input.read())
        }
        return input.take().also { if (it.isEmpty()) throw IOException("Malformed JSON") }
    }

    private fun expect(token: JsonToken) {
        val found = peek()
        check(found == token) { "Expected $token but was $found" }
    }

    /** A value (not a name) has been read: inside an object a name comes next. */
    private fun consumed() {
        peeked = null
        expectName = objects.lastOrNull() == true
    }

    private fun open(token: JsonToken, isObject: Boolean) {
        expect(token)
        input.read()
        peeked = null
        objects.add(isObject)
        expectName = isObject
    }

    private fun closeContainer(token: JsonToken) {
        expect(token)
        input.read()
        objects.removeAt(objects.lastIndex)
        consumed()
    }

    fun beginArray() = open(JsonToken.BEGIN_ARRAY, false)
    fun beginObject() = open(JsonToken.BEGIN_OBJECT, true)
    fun endArray() = closeContainer(JsonToken.END_ARRAY)
    fun endObject() = closeContainer(JsonToken.END_OBJECT)

    fun hasNext(): Boolean = peek().let { it != JsonToken.END_ARRAY && it != JsonToken.END_OBJECT }

    fun nextName(): String {
        expect(JsonToken.NAME)
        val c = input.peek()
        val name = if (c == '"'.code || c == '\''.code) quoted() else readLiteral()
        peeked = null
        expectName = false
        return name
    }

    fun nextString(): String {
        val found = peek()
        check(found == JsonToken.STRING || found == JsonToken.NUMBER) { "Expected a string but was $found" }
        // Unquoted values have already been read into [literal]
        val value = literal.ifEmpty { quoted() }
        literal = ""
        consumed()
        return value
    }

    fun nextDouble(): Double = nextString().toDouble()

    fun nextLong(): Long = nextString().let { it.toLongOrNull() ?: it.toDouble().toLong() }

    fun nextInt(): Int = nextLong().toInt()

    fun nextBoolean(): Boolean {
        expect(JsonToken.BOOLEAN)
        val value = literal == "true"
        literal = ""
        consumed()
        return value
    }

    fun nextNull() {
        expect(JsonToken.NULL)
        literal = ""
        consumed()
    }

    fun skipValue() {
        var depth = 0
        do {
            when (peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    beginArray()
                    depth++
                }
                JsonToken.BEGIN_OBJECT -> {
                    beginObject()
                    depth++
                }
                JsonToken.END_ARRAY -> {
                    endArray()
                    depth--
                }
                JsonToken.END_OBJECT -> {
                    endObject()
                    depth--
                }
                JsonToken.NAME -> nextName()
                JsonToken.STRING, JsonToken.NUMBER -> nextString()
                JsonToken.BOOLEAN -> nextBoolean()
                JsonToken.NULL -> nextNull()
                JsonToken.END_DOCUMENT -> return
            }
        } while (depth > 0)
    }

    private fun quoted(): String {
        val quote = input.read()
        input.begin()
        while (true) {
            when (val c = input.read()) {
                -1 -> throw IOException("Unterminated string")
                quote -> return input.take()
                '\\'.code -> escape()
                else -> input.add(c)
            }
        }
    }

    private fun escape() {
        when (val c = input.read()) {
            -1 -> throw IOException("Unterminated string")
            'n'.code -> input.add('\n'.code)
            't'.code -> input.add('\t'.code)
            'r'.code -> input.add('\r'.code)
            'b'.code -> input.add('\b'.code)
            'f'.code -> input.add(0x0C)
            'u'.code -> {
                val high = hex4()
                // A surrogate pair is two escapes that make one character
                if (high.isHighSurrogate() && input.peek() == '\\'.code) {
                    input.read()
                    if (input.peek() == 'u'.code) {
                        input.read()
                        input.add(charArrayOf(high, hex4()).concatToString())
                    } else {
                        input.add(high.toString())
                        escape()
                    }
                } else {
                    input.add(high.toString())
                }
            }
            else -> input.add(c)
        }
    }

    private fun hex4(): Char {
        val digits = CharArray(4) { input.read().toChar() }.concatToString()
        return (digits.toIntOrNull(16) ?: throw IOException("Bad escape")).toChar()
    }

    override fun close() = input.close()
}
