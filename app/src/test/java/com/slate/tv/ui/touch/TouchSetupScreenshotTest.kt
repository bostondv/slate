package com.slate.tv.ui.touch

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.theme.SlateTheme
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Lays the account screens out at phone and tablet size, and keeps pictures under build/ to compare by eye. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class TouchSetupScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val repository = Proxy.newProxyInstance(
        SlateRepositoryContract::class.java.classLoader,
        arrayOf(SlateRepositoryContract::class.java),
    ) { _, method, _ -> error("not used: ${method.name}") } as SlateRepositoryContract

    private fun form() = TouchSetupForm(
        repository, emptyList(), { null }, "phone", CoroutineScope(Dispatchers.Unconfined), {}, {},
    )

    private fun show(name: String, factor: FormFactor, content: @Composable () -> Unit) {
        compose.setContent {
            SlateTheme { CompositionLocalProvider(LocalFormFactor provides factor) { content() } }
        }
        compose.waitForIdle()
        save(compose.activity, name)
    }

    private fun save(activity: Activity, name: String) {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val folder = File("build/touch-shots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setup(device: String): @Composable () -> Unit = {
        TouchPlaylistForm(form(), device, "", onClose = null, onLink = {}, onLoadDevPlaylist = null)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun phoneSetup() {
        show("phone-setup", FormFactor.PHONE, setup("phone"))
        compose.onNodeWithText("Add playlist").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Link this phone").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletSetup() {
        show("tablet-setup", FormFactor.TABLET, setup("tablet"))
        compose.onNodeWithText("Add playlist").assertExists()
        compose.onNodeWithText("Link this tablet").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun phoneProfiles() {
        val profiles = listOf(
            ProfileModel(1L, "Sample One", isKids = false, hasPin = true, accentHex = 0xFF3B82F6),
            ProfileModel(2L, "A very long profile name here", isKids = true, hasPin = false, accentHex = 0xFF22C55E),
        )
        show("phone-profiles", FormFactor.PHONE) { ProfilePicker(profiles, 1L, false, true, {}, {}, {}, {}, null) }
        compose.onNodeWithText("Manage profiles").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun phonePin() {
        show("phone-pin", FormFactor.PHONE) { TouchPinPad("Enter PIN", {}, {}, onForgot = {}) }
        compose.onNodeWithText("Forgot PIN?").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xhdpi")
    fun phoneLandscapePin() {
        show("phone-land-pin", FormFactor.PHONE) { TouchPinPad("Enter PIN", {}, {}) }
        compose.onNodeWithText("0").assertIsDisplayed()
    }
}
