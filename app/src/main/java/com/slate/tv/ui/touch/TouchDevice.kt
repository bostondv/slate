package com.slate.tv.ui.touch

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/** What to call the device in hand: by its smallest width, so turning or splitting the screen never renames it. */
fun deviceWord(smallestWidthDp: Int): String = if (smallestWidthDp >= 600) "tablet" else "phone"

@Composable
fun rememberDeviceWord(): String = deviceWord(LocalConfiguration.current.smallestScreenWidthDp)

/** Messages shared with the TV app say "this TV"; here they name what is in the viewer's hand. */
fun touchWords(message: String, device: String): String =
    message.replace(Regex("\\b([Tt]his|[Yy]our|[Tt]he) TV\\b(?! (Shows|guide))")) { "${it.groupValues[1]} $device" }

/** The name the owner gave this device in Android's settings, or its model. */
fun deviceName(context: Context): String =
    Settings.Global.getString(context.contentResolver, "device_name")?.trim()?.ifBlank { null } ?: Build.MODEL

/** Opens [url] in this device's own browser. False when there is none. The address is never logged. */
fun openInBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    true
} catch (_: ActivityNotFoundException) {
    false
}
