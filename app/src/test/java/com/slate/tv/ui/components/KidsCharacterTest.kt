package com.slate.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsCharacterTest {

    @Test
    fun `the chosen character wins over the colour`() {
        assertEquals(KidsAvatarCharacter.OWL, kidsCharacter("OWL", KidsAvatarCharacter.entries.first().defaultAccentHex))
    }

    @Test
    fun `a profile that never chose keeps the character its colour always gave it`() {
        val before = KidsAvatarCharacter.entries.take(6)
        before.forEach { assertEquals(it, kidsCharacter("", it.defaultAccentHex)) }
        KidsAvatarCharacter.entries.forEach { assertTrue(kidsCharacter("", it.defaultAccentHex) in before) }
        assertTrue(kidsCharacter("A character from a newer version", 0L) in before)
    }
}
