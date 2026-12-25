package com.slate.tv.ui.theme

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import com.slate.tv.R

/**
 * Exact SLATE color palette from DESIGN.md (Factory Records / Saville Archival Discipline).
 */
@Immutable
data class SlateColorTokens(
    val canvas: Color = Color(0xFF0C0C0E),
    val rail: Color = Color(0xFF141417),
    val card: Color = Color(0xFF111114),
    val cardElevated: Color = Color(0xFF1C1C21),
    val surfaceOverlay: Color = Color(0xD60C0C0E),
    val hairlineSubtle: Color = Color(0xFF222228),
    val hairlineCard: Color = Color(0xFF27272E),
    val hairlineRail: Color = Color(0xFF2A2A31),
    val hairlineFocus: Color = Color(0x4DF4F2EC),
    val subtleHighlight: Color = Color(0x14F4F2EC),
    val inkPrimary: Color = Color(0xFFF4F2EC),
    val inkSecondary: Color = Color(0xFFA1A1AA),
    val inkMuted: Color = Color(0xFF868692),
    val focusBorder: Color = Color(0xFFF4F2EC),
    val ctaPrimaryBg: Color = Color(0xFFF4F2EC),
    val ctaPrimaryInk: Color = Color(0xFF0C0C0E),
    val stateLive: Color = Color(0xFFE5483B),
    val stateRating: Color = Color(0xFFF2C14E),
    val rgbRed: Color = Color(0xFFE5483B),
    val rgbGreen: Color = Color(0xFF22C55E),
    val rgbBlue: Color = Color(0xFF3B82F6),
    val accentMovie: Color = Color(0xFF3B82F6),
    val accentSeries: Color = Color(0xFF8B5CF6),
)

/** Archivo, condensed and heavy, as on getslate.fyi. For screen names and big titles only. */
val SlateTitleFont = FontFamily(Font(R.font.archivo_condensed, FontWeight.ExtraBold))

@Immutable
data class SlateTypographyRamp(
    val displayHero: TextStyle = TextStyle(
        fontFamily = SlateTitleFont,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 38.sp,
        lineHeight = 40.sp,
        fontFeatureSettings = "tnum",
    ),
    val screenTitle: TextStyle = TextStyle(
        fontFamily = SlateTitleFont,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 28.sp,
        lineHeight = 32.sp,
        fontFeatureSettings = "tnum",
    ),
    /** Rows, buttons and text tabs. */
    val rowText: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = (-0.005).em,
        fontFeatureSettings = "tnum",
    ),
    val rowHeading: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.015).em,
        fontFeatureSettings = "tnum",
    ),
    val cardTitle: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        letterSpacing = (-0.005).em,
    ),
    val bodySynopsis: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.em,
    ),
    val metaTabular: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.01.em,
        fontFeatureSettings = "tnum",
    ),
    val techReadout: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.01.em,
        fontFeatureSettings = "tnum",
    ),
)

val LocalSlateColors = staticCompositionLocalOf { SlateColorTokens() }
val LocalSlateTypography = staticCompositionLocalOf { SlateTypographyRamp() }
val LocalSlateReducedMotion = staticCompositionLocalOf { false }

private val SlateMaterialColorScheme = darkColorScheme(
    primary = Color(0xFFF4F2EC),
    onPrimary = Color(0xFF0C0C0E),
    secondary = Color(0xFF3B82F6),
    onSecondary = Color(0xFFF4F2EC),
    background = Color(0xFF0C0C0E),
    onBackground = Color(0xFFF4F2EC),
    surface = Color(0xFF111114),
    onSurface = Color(0xFFF4F2EC),
    surfaceVariant = Color(0xFF1C1C21),
    onSurfaceVariant = Color(0xFFA1A1AA),
    outline = Color(0xFF27272E),
    outlineVariant = Color(0xFF222228),
    error = Color(0xFFE5483B),
    onError = Color(0xFFF4F2EC),
)

object SlateTheme {
    val colors: SlateColorTokens
        @Composable get() = LocalSlateColors.current

    val typography: SlateTypographyRamp
        @Composable get() = LocalSlateTypography.current

    val isReducedMotion: Boolean
        @Composable get() = LocalSlateReducedMotion.current
}

@Composable
fun SlateTheme(
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }

    val colors = remember { SlateColorTokens() }
    val typography = remember { SlateTypographyRamp() }

    CompositionLocalProvider(
        LocalSlateColors provides colors,
        LocalSlateTypography provides typography,
        LocalSlateReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = SlateMaterialColorScheme,
            content = content,
        )
    }
}
