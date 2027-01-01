package com.slate.tv.e2e

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.net.URLEncoder
import java.util.regex.Pattern

/** references/features/onboarding-qr-companion.md */
class OnboardingQrCompanionTest : E2eTest() {
    @Test
    fun firstRunSetupFromThePhoneLandsOnHome() {
        clearApp()
        launch()
        awaitText("ADD YOUR SOURCE")
        awaitText("Slate is a player. It comes with no channels, playlists or content.")
        shot("setup")

        // With no playlist, Back leaves Slate rather than dismissing setup: it is still there on return
        back()
        launch()
        awaitText("ADD YOUR SOURCE")

        post("/${accessCode()}/setup", mapOf("mode" to "XTREAM", "name" to "Mock", "host" to mockUrl, "username" to "mock", "password" to "mock"))

        awaitGone("ADD YOUR SOURCE")
        awaitText("On TV now")
        awaitFocus("Play")
        shot("home-after-setup")
    }

    /** The six characters after the address on screen. */
    private fun accessCode(): String {
        val address = Pattern.compile(".*:8765/[a-z0-9]{6}")
        await("the setup address") { shows(address) }
        return com.slate.tv.benchmark.Tv.device.findObject(androidx.test.uiautomator.By.text(address)).text.substringAfterLast('/')
    }

    /** What the phone's form sends, over a plain socket: the app under test is on this device. */
    private fun post(path: String, fields: Map<String, String>) {
        val body = fields.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        Socket("127.0.0.1", 8765).use { socket ->
            socket.soTimeout = 15_000
            socket.getOutputStream().write(
                ("POST $path HTTP/1.1\r\nHost: 127.0.0.1:8765\r\nContent-Type: application/x-www-form-urlencoded\r\n" +
                    "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body").toByteArray(),
            )
            val status = socket.getInputStream().bufferedReader().readLine().orEmpty()
            assertTrue("setup page answered: $status", " 200 " in status)
        }
    }
}
