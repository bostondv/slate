package com.slate.tv.domain

/** Removes the panel boilerplate providers leave in programme descriptions and synopses. */
object TextCleaner {
    private val TAGGED_FIELD = Regex("""¤\s*[\p{L} ]{2,24}:[^¤\n]*""")
    private val DOUBLED_STOP = Regex("""(?<!\.)\.(?:\s*\.)(?!\.)""")
    private val EXTRA_SPACE = Regex("""[ \t]{2,}""")

    fun clean(text: String): String {
        if (text.isEmpty()) return text
        return text
            .replace(TAGGED_FIELD, " ")
            .replace("¤", " ")
            .replace(DOUBLED_STOP, ".")
            .replace(EXTRA_SPACE, " ")
            .trim()
    }
}
