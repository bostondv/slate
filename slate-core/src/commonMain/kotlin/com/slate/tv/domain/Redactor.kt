package com.slate.tv.domain

/** Strips playlist credentials from anything about to be logged or shown. */
object Redactor {
    private val URL = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*)://([^\s/?#"'<>]*)[^\s"'<>]*""")
    private val SECRET_PAIR = Regex("""(?i)\b(username|password|user|pass|token|api_key)=[^&\s"']+""")

    fun redact(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        return text
            .replace(URL) { "${it.groupValues[1]}://${it.groupValues[2].substringAfterLast('@')}/…" }
            .replace(SECRET_PAIR) { "${it.groupValues[1]}=…" }
    }
}
