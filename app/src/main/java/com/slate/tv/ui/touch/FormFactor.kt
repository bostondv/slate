package com.slate.tv.ui.touch

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

enum class FormFactor { TV, PHONE, TABLET }

/**
 * TV by the device; otherwise by the current window, so split screen and rotation move between the phone and
 * tablet layouts. A short window is a phone however wide: a phone on its side has no room for the tablet one.
 */
fun formFactorFor(isTelevision: Boolean, widthDp: Int, heightDp: Int): FormFactor = when {
    isTelevision -> FormFactor.TV
    widthDp >= TABLET_MIN_WIDTH_DP && heightDp >= TABLET_MIN_HEIGHT_DP -> FormFactor.TABLET
    else -> FormFactor.PHONE
}

private const val TABLET_MIN_WIDTH_DP = 600
private const val TABLET_MIN_HEIGHT_DP = 480

fun Context.isTelevision(): Boolean =
    getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

@Composable
fun rememberFormFactor(): FormFactor {
    val context = LocalContext.current
    val television = remember(context) { context.isTelevision() }
    val configuration = LocalConfiguration.current
    return formFactorFor(television, configuration.screenWidthDp, configuration.screenHeightDp)
}

val LocalFormFactor = staticCompositionLocalOf { FormFactor.TV }
