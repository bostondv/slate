package com.slate.tv.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The wordmark is drawn in the app, the TV banner, the phone setup page and the brand files, always the same. */
class WordmarkTest {

    @Test
    fun `every copy of the wordmark has the same outlines`() {
        listOf(
            "../brand/slate-lockup-dark.svg",
            "../brand/slate-lockup-light.svg",
            "../brand/slate-tv-banner.svg",
            "src/main/res/drawable/tv_banner.xml",
            "src/main/java/com/slate/tv/data/remote/LocalQrSetupServer.kt",
        ).forEach { path -> assertTrue(path, WORDMARK_PATH in File(path).readText()) }
    }
}
