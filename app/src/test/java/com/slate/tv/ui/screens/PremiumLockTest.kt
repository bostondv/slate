package com.slate.tv.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.slate.tv.ui.theme.SlateTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What needs Premium carries a lock, keeps its plain name, and still answers a press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class PremiumLockTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `only the locked row has the lock, and choosing it runs its action`() {
        val chosen = mutableListOf<String>()
        compose.setContent {
            SlateTheme {
                ChannelMenu(
                    title = "Meridian One",
                    items = listOf(
                        ChannelMenuItem("Watch") { chosen += "watch" },
                        ChannelMenuItem("Record now", locked = true) { chosen += "record" },
                    ),
                    onDismiss = {},
                )
            }
        }
        compose.onAllNodes(hasContentDescription("Needs Premium"), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasText("Premium", substring = true), useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Record now").performClick()
        assertEquals(listOf("record"), chosen)
    }
}
