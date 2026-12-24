package com.slate.tv.ui

import com.slate.tv.ui.screens.maskAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MaskAddressTest {
    @Test
    fun neverShowsTheServerOrAccountInFull() {
        val masked = maskAddress("http://alice:secret@provider.example.com:8080/get.php?username=alice&password=secret")
        assertEquals("pro•••", masked)
        assertFalse(masked.contains("secret"))
        assertEquals("", maskAddress(""))
    }
}
