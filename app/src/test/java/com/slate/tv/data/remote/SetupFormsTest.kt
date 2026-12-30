package com.slate.tv.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupFormsTest {

    private fun check(mode: String, vararg values: Pair<String, String>, name: String = "", language: String = "") =
        checkPlaylistSetup(mode, name, language, emptyList()) { mapOf(*values)[it] }

    @Test
    fun xtreamNeedsAllThreeAndTrimsThem() {
        assertEquals(SetupCheck.Problem(MISSING_FIELDS), check("XTREAM", "host" to "h", "username" to "u"))
        assertEquals(
            SetupCheck.Ready(PlaylistSetupSubmission.Xtream("My Playlist", "h:8080", "u", "p", "EN")),
            check("XTREAM", "host" to " h:8080 ", "username" to "u ", "password" to " p "),
        )
    }

    @Test
    fun m3uNeedsOnlyItsAddress() {
        assertEquals(SetupCheck.Problem(MISSING_FIELDS), check("M3U"))
        assertEquals(
            SetupCheck.Ready(PlaylistSetupSubmission.M3u("Home", "http://x/list.m3u", "", "FR")),
            check("M3U", "m3u_url" to "http://x/list.m3u", name = " Home ", language = "FR"),
        )
    }

    @Test
    fun aBadMacIsSaidInItsOwnWords() {
        assertEquals(
            SetupCheck.Problem(BAD_MAC),
            check("STALKER", "portal_url" to "http://p/c", "mac_address" to "nonsense"),
        )
    }

    @Test
    fun aPersonalSourceWithoutItsAdapterIsNotReadAsXtream() {
        assertEquals(
            SetupCheck.Problem(MISSING_FIELDS),
            check("PLEX", "host" to "h", "username" to "u", "password" to "p"),
        )
    }

    @Test
    fun aNetworkFolderNeedsServerAndShare() {
        assertNull(smbFolderFrom { mapOf("smb_host" to "nas")[it] })
        val config = smbFolderFrom { mapOf("smb_host" to " nas ", "smb_share" to "Media", "smb_pass" to " p ")[it] }!!
        assertEquals("nas", config.host)
        assertEquals("SLATE Recordings", config.folder)
        assertEquals(" p ", config.password)
    }

    @Test
    fun onlyOurOwnPairingMessagesAreShown() {
        assertEquals("Quick Connect is off.", pairingProblem(Exception("Quick Connect is off.")))
        assertEquals("Couldn't reach the server.", pairingProblem(Exception("Failed to connect to http://10.0.0.1")))
    }
}
