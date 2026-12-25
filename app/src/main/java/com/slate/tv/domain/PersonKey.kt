package com.slate.tv.domain

/** A person page's entry on the detail stack, which otherwise holds item keys. */
object PersonKey {
    private const val PREFIX = "PERSON:"

    fun of(personId: Int): String = PREFIX + personId

    /** Null when [key] is a title's. */
    fun personId(key: String?): Int? =
        key?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toIntOrNull()
}
