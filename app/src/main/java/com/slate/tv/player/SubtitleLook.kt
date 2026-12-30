package com.slate.tv.player

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.slate.tv.domain.SubtitleSize
import com.slate.tv.domain.SubtitleStyle

// How subtitles look on both engines. MEDIUM + STANDARD changes nothing: Media3 then follows the
// system caption style and LibVLC its own defaults. Picture subtitles (PGS, DVB) keep their own look.

internal val SubtitleSize.scale: Float
    get() = when (this) {
        SubtitleSize.SMALL -> 0.75f
        SubtitleSize.MEDIUM -> 1f
        SubtitleSize.LARGE -> 1.3f
        SubtitleSize.EXTRA_LARGE -> 1.65f
    }

private val CAPTION_YELLOW = Color.rgb(255, 224, 64)

/** The TV's own caption text size setting still applies on top. */
private fun Context.captionFontScale(): Float {
    val captions = getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager ?: return 1f
    return if (captions.isEnabled) captions.fontScale else 1f
}

@OptIn(UnstableApi::class)
private fun captionStyle(style: SubtitleStyle): CaptionStyleCompat? {
    fun outlined(ink: Int) = CaptionStyleCompat(
        ink, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null,
    )
    return when (style) {
        SubtitleStyle.STANDARD -> null
        SubtitleStyle.OUTLINE -> outlined(Color.WHITE)
        SubtitleStyle.BOX -> CaptionStyleCompat(
            Color.WHITE, Color.BLACK, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null,
        )
        SubtitleStyle.YELLOW -> outlined(CAPTION_YELLOW)
    }
}

@OptIn(UnstableApi::class)
internal fun SubtitleView.applyLook(size: SubtitleSize, style: SubtitleStyle) {
    val preset = captionStyle(style)
    if (preset == null) setUserDefaultStyle() else setStyle(preset)
    // A stream's own colours and sizes would undo the viewer's choice
    setApplyEmbeddedStyles(preset == null)
    setApplyEmbeddedFontSizes(preset == null && size == SubtitleSize.MEDIUM)
    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * context.captionFontScale() * size.scale)
}

/** LibVLC takes these when it starts, so a change shows from the next video. */
internal fun vlcSubtitleOptions(size: SubtitleSize, style: SubtitleStyle): List<String> = buildList {
    // Picture height divided by this is the font size; 16 is VLC's own
    if (size != SubtitleSize.MEDIUM) add("--freetype-rel-fontsize=${(16 / size.scale).toInt()}")
    fun rgb(color: Int) = color and 0xFFFFFF
    when (style) {
        SubtitleStyle.STANDARD -> Unit
        SubtitleStyle.OUTLINE -> {
            add("--freetype-color=${rgb(Color.WHITE)}")
            add("--freetype-background-opacity=0")
        }
        SubtitleStyle.BOX -> {
            add("--freetype-color=${rgb(Color.WHITE)}")
            add("--freetype-background-color=0")
            add("--freetype-background-opacity=255")
            add("--freetype-outline-thickness=0")
        }
        SubtitleStyle.YELLOW -> {
            add("--freetype-color=${rgb(CAPTION_YELLOW)}")
            add("--freetype-background-opacity=0")
        }
    }
}

/** One sample line, drawn by the same view the player uses, at the size it has full screen. */
@OptIn(UnstableApi::class)
@Composable
internal fun SubtitlePreview(size: SubtitleSize, style: SubtitleStyle, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            SubtitleView(context).apply {
                isFocusable = false
                setBottomPaddingFraction(0f)
                setCues(listOf(Cue.Builder().setText("Subtitles will look like this.").build()))
            }
        },
        update = { view ->
            view.applyLook(size, style)
            // Full screen is sideways, however the device is held now
            val screen = view.resources.displayMetrics.run { minOf(widthPixels, heightPixels) }
            view.setFixedTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                screen * SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * view.context.captionFontScale() * size.scale,
            )
        },
        modifier = modifier,
    )
}
