package com.slate.tv.core

import kotlinx.io.IOException
import kotlinx.io.Source

/**
 * The part of the XmlPull API the guide parser uses, over UTF-8 bytes. Namespaces are not processed,
 * unknown entities are left as written, and a cut-off document throws.
 */
class XmlPullParser(source: Source) {
    private val input = ByteScanner(source).apply { skipBom() }
    private val attributes = HashMap<String, String>()
    private var depth = 0
    private var selfClosed = false

    /** True once a '<' ending a run of text has been taken. */
    private var opened = false

    var name: String = ""
        private set
    var text: String = ""
        private set
    var eventType: Int = START_DOCUMENT
        private set

    fun getAttributeValue(attribute: String): String? = attributes[attribute]

    fun next(): Int {
        eventType = advance()
        return eventType
    }

    private fun advance(): Int {
        if (selfClosed) {
            selfClosed = false
            depth--
            return END_TAG
        }
        val pending = StringBuilder()
        while (true) {
            if (!opened) {
                val c = input.peek()
                if (c < 0) {
                    if (depth > 0) throw IOException("Unexpected end of XML")
                    return END_DOCUMENT
                }
                if (c != '<'.code) {
                    pending.append(decode(readUntilByte('<'.code)))
                    continue
                }
                input.read()
            }
            opened = false
            when (input.peek()) {
                '!'.code -> {
                    input.read()
                    declaration(pending)
                }
                '?'.code -> skipPast("?>")
                else -> {
                    if (pending.isNotEmpty()) {
                        opened = true
                        text = pending.toString()
                        return TEXT
                    }
                    return if (input.peek() == '/'.code) endTag() else startTag()
                }
            }
        }
    }

    private fun readUntilByte(stop: Int): String {
        input.begin()
        while (true) {
            val c = input.peek()
            if (c < 0 || c == stop) return input.take()
            input.add(input.read())
        }
    }

    private fun skipPast(end: String): String {
        input.begin()
        while (!input.endsWith(end)) {
            val c = input.read()
            if (c < 0) throw IOException("Unexpected end of XML")
            input.add(c)
        }
        return input.take(dropLast = end.length)
    }

    /** After "<!": a comment, CDATA or DOCTYPE. */
    private fun declaration(pending: StringBuilder) {
        when (input.peek()) {
            '-'.code -> skipPast("-->")
            '['.code -> pending.append(skipPast("]]>").removePrefix("[CDATA["))
            else -> {
                var brackets = 0
                while (true) {
                    when (input.read()) {
                        -1 -> throw IOException("Unexpected end of XML")
                        '['.code -> brackets++
                        ']'.code -> brackets--
                        '>'.code -> if (brackets <= 0) return
                    }
                }
            }
        }
    }

    private fun skipSpace() {
        while (input.peek() in 0..' '.code) input.read()
    }

    private fun readName(): String {
        input.begin()
        while (true) {
            val c = input.peek()
            if (c <= ' '.code || c == '>'.code || c == '/'.code || c == '='.code) return input.take()
            input.add(input.read())
        }
    }

    private fun endTag(): Int {
        input.read()
        name = readName()
        skipPast(">")
        depth--
        return END_TAG
    }

    private fun startTag(): Int {
        name = readName()
        if (name.isEmpty()) throw IOException("Malformed XML")
        attributes.clear()
        depth++
        while (true) {
            skipSpace()
            when (input.peek()) {
                -1 -> throw IOException("Unexpected end of XML")
                '>'.code -> {
                    input.read()
                    return START_TAG
                }
                '/'.code -> {
                    input.read()
                    skipPast(">")
                    selfClosed = true
                    return START_TAG
                }
                else -> attribute()
            }
        }
    }

    private fun attribute() {
        val key = readName()
        skipSpace()
        if (input.peek() != '='.code) throw IOException("Malformed XML attribute")
        input.read()
        skipSpace()
        val quote = input.read()
        if (quote != '"'.code && quote != '\''.code) throw IOException("Malformed XML attribute")
        val value = readUntilByte(quote)
        if (input.read() != quote) throw IOException("Unexpected end of XML")
        attributes[key] = decode(value)
    }

    private fun decode(raw: String): String {
        if ('&' !in raw) return raw
        return ENTITY.replace(raw) { match ->
            val body = match.groupValues[1]
            when {
                body == "amp" -> "&"
                body == "lt" -> "<"
                body == "gt" -> ">"
                body == "quot" -> "\""
                body == "apos" -> "'"
                body.startsWith("#") -> {
                    val code = if (body.startsWith("#x")) body.substring(2).toIntOrNull(16) else body.substring(1).toIntOrNull()
                    code?.let(::codePoint) ?: match.value
                }
                else -> match.value
            }
        }
    }

    private fun codePoint(code: Int): String? = when (code) {
        in 0..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> {
            val offset = code - 0x10000
            charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
        }
        else -> null
    }

    companion object {
        const val START_DOCUMENT = 0
        const val END_DOCUMENT = 1
        const val START_TAG = 2
        const val END_TAG = 3
        const val TEXT = 4
        private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    }
}
