package com.slate.tv.core

/** An http(s) address, parsed and escaped the way OkHttp's HttpUrl does it. */
class HttpUrl private constructor(
    val scheme: String,
    private val userInfo: String,
    val host: String,
    val port: Int,
    private val path: String,
    private val query: String?,
) {
    fun newBuilder() = Builder(scheme, userInfo, host, port, path, query)

    fun queryParameter(name: String): String? {
        val raw = query ?: return null
        val encodedName = percentEncode(name, QUERY)
        for (pair in raw.split('&')) {
            val eq = pair.indexOf('=')
            val key = if (eq < 0) pair else pair.substring(0, eq)
            if (formDecode(key) == name || key == encodedName) {
                return if (eq < 0) "" else formDecode(pair.substring(eq + 1))
            }
        }
        return null
    }

    override fun toString(): String = buildString {
        append(scheme).append("://")
        if (userInfo.isNotEmpty()) append(userInfo).append('@')
        if (':' in host) append('[').append(host).append(']') else append(host)
        if (port != defaultPort(scheme)) append(':').append(port)
        append(path)
        if (query != null) append('?').append(query)
    }

    class Builder internal constructor(
        private val scheme: String,
        private val userInfo: String,
        private val host: String,
        private var port: Int,
        private var path: String,
        private var query: String?,
    ) {
        fun port(value: Int) = apply { port = value }

        fun addQueryParameter(name: String, value: String) = apply {
            val pair = "${percentEncode(name, QUERY)}=${percentEncode(value, QUERY)}"
            query = query?.takeIf { it.isNotEmpty() }?.let { "$it&$pair" } ?: pair
        }

        fun addPathSegments(segments: String) = apply {
            val added = segments.split('/').joinToString("/") { percentEncode(it, SEGMENT) }
            path = path.removeSuffix("/") + "/" + added
        }

        fun build() = HttpUrl(scheme, userInfo, host, port, path, query)
    }

    companion object {
        private const val QUERY = " !\"#\$&'(),/:;<=>?@[]\\^`{|}~+%"
        private const val SEGMENT = " \"<>^`{}|/\\?#%"
        private const val FORM_RESERVED = " !\"#\$%&'()+,/:;<=>?@[\\]^`{|}~"
        private val HEX = "0123456789ABCDEF"

        private fun defaultPort(scheme: String) = if (scheme == "https") 443 else 80

        fun percentEncode(text: String, reserved: String): String = buildString {
            for (byte in text.encodeToByteArray()) {
                val code = byte.toInt() and 0xFF
                if (code < 0x21 && ' ' in reserved || code < 0x20 || code >= 0x7F || code.toChar() in reserved) {
                    append('%').append(HEX[code shr 4]).append(HEX[code and 15])
                } else {
                    append(code.toChar())
                }
            }
        }

        /** As a form field is written: spaces become `+`, and only letters, digits and `.-*_` stay. */
        fun formEncode(text: String): String = percentEncode(text, FORM_RESERVED).replace("%20", "+")

        fun formDecode(text: String): String {
            val bytes = text.replace('+', ' ').encodeToByteArray()
            val out = ByteArray(bytes.size)
            var size = 0
            var i = 0
            while (i < bytes.size) {
                val escaped = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) {
                    bytes.decodeToString(i + 1, i + 3).toIntOrNull(16)
                } else {
                    null
                }
                if (escaped != null) {
                    out[size++] = escaped.toByte()
                    i += 3
                } else {
                    out[size++] = bytes[i++]
                }
            }
            return out.decodeToString(0, size)
        }

        fun String.toHttpUrlOrNull(): HttpUrl? {
            val text = trim()
            val scheme = text.substringBefore("://", "").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val rest = text.substringAfter("://").substringBefore('#')
            val end = rest.indexOfFirst { it == '/' || it == '?' || it == '\\' }.let { if (it < 0) rest.length else it }
            val authority = rest.substring(0, end)
            val userInfo = authority.substringBeforeLast('@', "")
            val server = authority.substringAfterLast('@')
            val portCut = server.lastIndexOf(':').takeIf { it > server.lastIndexOf(']') } ?: -1
            val rawHost = if (portCut < 0) server else server.substring(0, portCut)
            val host = rawHost.removePrefix("[").removeSuffix("]").lowercase()
            if (host.isEmpty() || host.any { it <= ' ' || it in "%<>\"^`{}|\\" }) return null
            if (':' in host && !rawHost.startsWith("[")) return null
            val portText = if (portCut < 0) "" else server.substring(portCut + 1)
            val port = if (portText.isEmpty()) defaultPort(scheme) else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val tail = rest.substring(end)
            val rawPath = tail.substringBefore('?').replace('\\', '/').ifEmpty { "/" }
            val query = if ('?' in tail) escapeRest(tail.substringAfter('?'), " \"'<>#") else null
            return HttpUrl(scheme, userInfo, host, port, escapeRest(rawPath, " \"<>^`{}|?#"), query)
        }

        fun String.toHttpUrl(): HttpUrl = toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid URL")

        /** Escapes what may not appear, keeping escapes already there. */
        private fun escapeRest(text: String, reserved: String) = percentEncode(text, reserved)
    }
}
