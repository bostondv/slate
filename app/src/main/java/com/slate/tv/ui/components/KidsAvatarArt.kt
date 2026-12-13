package com.slate.tv.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.slate.tv.ui.theme.SlateTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Curated geometric vector character catalog for Kids profiles (BOZ-14).
 * Pure Compose Canvas illustrations — zero external images, zero emoji, all colors from SlateTheme.
 */
enum class KidsAvatarCharacter(
    val label: String,
    val defaultAccentHex: Long,
) {
    ROCKET("Rocket", 0xFF3B82F6L),
    ROBOT("Bot", 0xFF06B6D4L),
    PLANET("Saturn", 0xFF8B5CF6L),
    FOX("Fox", 0xFFE5483BL),
    DINO("Dino", 0xFF22C55EL),
    SUNBURST("Sun", 0xFFF2C14EL),
}

/**
 * Deterministically maps a Kids profile's stored accent hex to one of the 6 preset characters
 * without requiring a Room database schema migration.
 */
fun kidsCharacterForAccent(accentHex: Long): KidsAvatarCharacter {
    return KidsAvatarCharacter.entries.firstOrNull { it.defaultAccentHex == accentHex }
        ?: KidsAvatarCharacter.entries[
            (accentHex.hashCode() and 0x7fffffff) % KidsAvatarCharacter.entries.size,
        ]
}

/**
 * Renders a crisp archival geometric vector character on a subtly shaded matte tile.
 */
@Composable
fun KidsAvatarArt(
    character: KidsAvatarCharacter,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val inkLight = colors.inkPrimary
    val inkDark = colors.canvas
    val inkMid = colors.cardElevated
    val warmGold = colors.stateRating
    val coralRed = colors.rgbRed
    val brightGreen = colors.rgbGreen
    val cobaltBlue = colors.rgbBlue

    Box(
        modifier = modifier
            .background(backgroundColor)
            .background(
                Brush.linearGradient(
                    0.0f to inkLight.copy(alpha = 0.14f),
                    0.5f to Color.Transparent,
                    1.0f to inkDark.copy(alpha = 0.28f),
                ),
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val scale = min(size.width, size.height) / 100f
            val ox = (size.width - 100f * scale) / 2f
            val oy = (size.height - 100f * scale) / 2f

            fun pt(x: Float, y: Float) = Offset(ox + x * scale, oy + y * scale)
            fun sz(w: Float, h: Float) = Size(w * scale, h * scale)

            when (character) {
                KidsAvatarCharacter.ROCKET -> drawRocket(
                    pt = ::pt,
                    sz = ::sz,
                    s = scale,
                    inkLight = inkLight,
                    inkDark = inkDark,
                    warmGold = warmGold,
                    coralRed = coralRed,
                    cobaltBlue = cobaltBlue,
                )

                KidsAvatarCharacter.ROBOT -> drawRobot(
                    pt = ::pt,
                    sz = ::sz,
                    s = scale,
                    inkLight = inkLight,
                    inkDark = inkDark,
                    inkMid = inkMid,
                    warmGold = warmGold,
                    coralRed = coralRed,
                )

                KidsAvatarCharacter.PLANET -> drawPlanet(
                    pt = ::pt,
                    sz = ::sz,
                    s = scale,
                    inkLight = inkLight,
                    inkDark = inkDark,
                    warmGold = warmGold,
                    coralRed = coralRed,
                )

                KidsAvatarCharacter.FOX -> drawFox(
                    pt = ::pt,
                    s = scale,
                    inkLight = inkLight,
                    inkDark = inkDark,
                    warmGold = warmGold,
                )

                KidsAvatarCharacter.DINO -> drawDino(
                    pt = ::pt,
                    s = scale,
                    inkLight = inkLight,
                    inkDark = inkDark,
                    warmGold = warmGold,
                    brightGreen = brightGreen,
                )

                KidsAvatarCharacter.SUNBURST -> drawSunburst(
                    pt = ::pt,
                    s = scale,
                    inkLight = inkLight,
                    inkDark = inkDark,
                    coralRed = coralRed,
                )
            }
        }
    }
}

private fun DrawScope.drawRocket(
    pt: (Float, Float) -> Offset,
    sz: (Float, Float) -> Size,
    s: Float,
    inkLight: Color,
    inkDark: Color,
    warmGold: Color,
    coralRed: Color,
    cobaltBlue: Color,
) {
    // Twinkling background stars
    drawFourPointStar(pt(18f, 22f), 4.5f * s, inkLight.copy(alpha = 0.85f))
    drawFourPointStar(pt(82f, 28f), 3.8f * s, warmGold.copy(alpha = 0.9f))
    drawCircle(inkLight.copy(alpha = 0.65f), radius = 1.8f * s, center = pt(22f, 76f))
    drawCircle(inkLight.copy(alpha = 0.55f), radius = 1.6f * s, center = pt(80f, 72f))

    // Exhaust flame (outer coral, inner warm gold)
    val outerFlame = Path().apply {
        moveTo(pt(41f, 73f).x, pt(41f, 73f).y)
        quadraticTo(pt(39f, 84f).x, pt(39f, 84f).y, pt(50f, 91f).x, pt(50f, 91f).y)
        quadraticTo(pt(61f, 84f).x, pt(61f, 84f).y, pt(59f, 73f).x, pt(59f, 73f).y)
        close()
    }
    drawPath(outerFlame, color = coralRed)

    val innerFlame = Path().apply {
        moveTo(pt(45f, 73f).x, pt(45f, 73f).y)
        quadraticTo(pt(45f, 80f).x, pt(45f, 80f).y, pt(50f, 85f).x, pt(50f, 85f).y)
        quadraticTo(pt(55f, 80f).x, pt(55f, 80f).y, pt(55f, 73f).x, pt(55f, 73f).y)
        close()
    }
    drawPath(innerFlame, color = warmGold)

    // Left & right tail fins
    val leftFin = Path().apply {
        moveTo(pt(35f, 52f).x, pt(35f, 52f).y)
        lineTo(pt(23f, 72f).x, pt(23f, 72f).y)
        lineTo(pt(37f, 69f).x, pt(37f, 69f).y)
        close()
    }
    val rightFin = Path().apply {
        moveTo(pt(65f, 52f).x, pt(65f, 52f).y)
        lineTo(pt(77f, 72f).x, pt(77f, 72f).y)
        lineTo(pt(63f, 69f).x, pt(63f, 69f).y)
        close()
    }
    drawPath(leftFin, color = coralRed)
    drawPath(rightFin, color = coralRed)

    // Rocket fuselage
    val body = Path().apply {
        moveTo(pt(50f, 13f).x, pt(50f, 13f).y)
        cubicTo(
            pt(64f, 24f).x, pt(64f, 24f).y,
            pt(67f, 46f).x, pt(67f, 46f).y,
            pt(62f, 71f).x, pt(62f, 71f).y,
        )
        lineTo(pt(38f, 71f).x, pt(38f, 71f).y)
        cubicTo(
            pt(33f, 46f).x, pt(33f, 46f).y,
            pt(36f, 24f).x, pt(36f, 24f).y,
            pt(50f, 13f).x, pt(50f, 13f).y,
        )
        close()
    }
    drawPath(body, color = inkLight)

    // Nose cone accent cap
    val nose = Path().apply {
        moveTo(pt(50f, 13f).x, pt(50f, 13f).y)
        quadraticTo(pt(58f, 20f).x, pt(58f, 20f).y, pt(60.5f, 28f).x, pt(60.5f, 28f).y)
        lineTo(pt(39.5f, 28f).x, pt(39.5f, 28f).y)
        quadraticTo(pt(42f, 20f).x, pt(42f, 20f).y, pt(50f, 13f).x, pt(50f, 13f).y)
        close()
    }
    drawPath(nose, color = coralRed)

    // Nozzle base collar
    drawRoundRect(
        color = inkDark,
        topLeft = pt(39f, 69f),
        size = sz(22f, 5.5f),
        cornerRadius = CornerRadius(2f * s, 2f * s),
    )

    // Circular porthole window
    drawCircle(color = inkDark, radius = 9.5f * s, center = pt(50f, 46f))
    drawCircle(color = cobaltBlue, radius = 6.5f * s, center = pt(50f, 46f))
    drawCircle(color = inkLight.copy(alpha = 0.85f), radius = 2.2f * s, center = pt(47.5f, 43.5f))
}

private fun DrawScope.drawRobot(
    pt: (Float, Float) -> Offset,
    sz: (Float, Float) -> Size,
    s: Float,
    inkLight: Color,
    inkDark: Color,
    inkMid: Color,
    warmGold: Color,
    coralRed: Color,
) {
    // Antenna stem + glowing beacon
    drawLine(
        color = inkDark,
        start = pt(50f, 28f),
        end = pt(50f, 16f),
        strokeWidth = 3.2f * s,
        cap = StrokeCap.Round,
    )
    drawCircle(color = coralRed, radius = 5f * s, center = pt(50f, 14f))
    drawCircle(color = inkLight.copy(alpha = 0.7f), radius = 1.6f * s, center = pt(48.5f, 12.5f))

    // Side ear dials
    drawRoundRect(
        color = inkDark,
        topLeft = pt(15f, 44f),
        size = sz(7f, 18f),
        cornerRadius = CornerRadius(3f * s, 3f * s),
    )
    drawRoundRect(
        color = inkDark,
        topLeft = pt(78f, 44f),
        size = sz(7f, 18f),
        cornerRadius = CornerRadius(3f * s, 3f * s),
    )

    // Boxy TV head shell
    drawRoundRect(
        color = inkLight,
        topLeft = pt(21f, 28f),
        size = sz(58f, 48f),
        cornerRadius = CornerRadius(10f * s, 10f * s),
    )

    // Recessed CRT face screen
    drawRoundRect(
        color = inkDark,
        topLeft = pt(28f, 35f),
        size = sz(44f, 34f),
        cornerRadius = CornerRadius(6f * s, 6f * s),
    )

    // Friendly glowing eyes
    drawCircle(color = warmGold, radius = 5.2f * s, center = pt(41f, 49f))
    drawCircle(color = warmGold, radius = 5.2f * s, center = pt(59f, 49f))
    drawCircle(color = inkLight, radius = 1.8f * s, center = pt(39.5f, 47.5f))
    drawCircle(color = inkLight, radius = 1.8f * s, center = pt(57.5f, 47.5f))

    // Cheerful geometric smile
    val smile = Path().apply {
        moveTo(pt(42f, 59f).x, pt(42f, 59f).y)
        quadraticTo(pt(50f, 65f).x, pt(50f, 65f).y, pt(58f, 59f).x, pt(58f, 59f).y)
    }
    drawPath(
        path = smile,
        color = inkLight,
        style = Stroke(width = 2.6f * s, cap = StrokeCap.Round),
    )

    // Neck + shoulder pedestal
    drawRoundRect(
        color = inkMid,
        topLeft = pt(42f, 76f),
        size = sz(16f, 6f),
        cornerRadius = CornerRadius(2f * s, 2f * s),
    )
    drawRoundRect(
        color = inkLight.copy(alpha = 0.9f),
        topLeft = pt(30f, 81f),
        size = sz(40f, 8f),
        cornerRadius = CornerRadius(4f * s, 4f * s),
    )
}

private fun DrawScope.drawPlanet(
    pt: (Float, Float) -> Offset,
    sz: (Float, Float) -> Size,
    s: Float,
    inkLight: Color,
    inkDark: Color,
    warmGold: Color,
    coralRed: Color,
) {
    // Twinkling stars
    drawFourPointStar(pt(20f, 22f), 5f * s, warmGold)
    drawFourPointStar(pt(80f, 20f), 3.6f * s, inkLight.copy(alpha = 0.9f))
    drawFourPointStar(pt(78f, 78f), 4.2f * s, warmGold.copy(alpha = 0.85f))
    drawCircle(inkLight.copy(alpha = 0.65f), radius = 1.8f * s, center = pt(24f, 78f))

    val center = pt(50f, 50f)

    // Back half of Saturn ring (tilted -22 degrees)
    rotate(degrees = -22f, pivot = center) {
        drawArc(
            color = warmGold,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = pt(10f, 38f),
            size = sz(80f, 24f),
            style = Stroke(width = 6.5f * s, cap = StrokeCap.Round),
        )
    }

    // Planet body
    drawCircle(color = inkLight, radius = 23f * s, center = center)

    // Stylized atmospheric bands clipped inside planet silhouette
    drawArc(
        color = coralRed.copy(alpha = 0.85f),
        startAngle = 205f,
        sweepAngle = 130f,
        useCenter = false,
        topLeft = pt(31f, 34f),
        size = sz(38f, 16f),
        style = Stroke(width = 4.2f * s, cap = StrokeCap.Round),
    )
    drawArc(
        color = inkDark.copy(alpha = 0.18f),
        startAngle = 20f,
        sweepAngle = 140f,
        useCenter = false,
        topLeft = pt(32f, 52f),
        size = sz(36f, 14f),
        style = Stroke(width = 4.5f * s, cap = StrokeCap.Round),
    )

    // Front half of Saturn ring overlapping planet
    rotate(degrees = -22f, pivot = center) {
        drawArc(
            color = warmGold,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = pt(10f, 38f),
            size = sz(80f, 24f),
            style = Stroke(width = 6.5f * s, cap = StrokeCap.Round),
        )
        drawArc(
            color = inkLight.copy(alpha = 0.55f),
            startAngle = 12f,
            sweepAngle = 156f,
            useCenter = false,
            topLeft = pt(13f, 40f),
            size = sz(74f, 20f),
            style = Stroke(width = 1.6f * s, cap = StrokeCap.Round),
        )
    }
}

private fun DrawScope.drawFox(
    pt: (Float, Float) -> Offset,
    s: Float,
    inkLight: Color,
    inkDark: Color,
    warmGold: Color,
) {
    // Pointed outer ears
    val leftEar = Path().apply {
        moveTo(pt(22f, 48f).x, pt(22f, 48f).y)
        lineTo(pt(24f, 18f).x, pt(24f, 18f).y)
        lineTo(pt(45f, 34f).x, pt(45f, 34f).y)
        close()
    }
    val rightEar = Path().apply {
        moveTo(pt(78f, 48f).x, pt(78f, 48f).y)
        lineTo(pt(76f, 18f).x, pt(76f, 18f).y)
        lineTo(pt(55f, 34f).x, pt(55f, 34f).y)
        close()
    }
    drawPath(leftEar, color = inkLight)
    drawPath(rightEar, color = inkLight)

    // Inner dark ear triangles
    val leftInnerEar = Path().apply {
        moveTo(pt(26.5f, 41f).x, pt(26.5f, 41f).y)
        lineTo(pt(27.5f, 25f).x, pt(27.5f, 25f).y)
        lineTo(pt(39f, 35f).x, pt(39f, 35f).y)
        close()
    }
    val rightInnerEar = Path().apply {
        moveTo(pt(73.5f, 41f).x, pt(73.5f, 41f).y)
        lineTo(pt(72.5f, 25f).x, pt(72.5f, 25f).y)
        lineTo(pt(61f, 35f).x, pt(61f, 35f).y)
        close()
    }
    drawPath(leftInnerEar, color = inkDark)
    drawPath(rightInnerEar, color = inkDark)

    // Geometric fox head silhouette
    val head = Path().apply {
        moveTo(pt(20f, 52f).x, pt(20f, 52f).y)
        lineTo(pt(34f, 32f).x, pt(34f, 32f).y)
        lineTo(pt(66f, 32f).x, pt(66f, 32f).y)
        lineTo(pt(80f, 52f).x, pt(80f, 52f).y)
        lineTo(pt(50f, 82f).x, pt(50f, 82f).y)
        close()
    }
    drawPath(head, color = warmGold)

    // Crisp bone-white cheek ruffs
    val leftCheek = Path().apply {
        moveTo(pt(20f, 52f).x, pt(20f, 52f).y)
        lineTo(pt(43f, 60f).x, pt(43f, 60f).y)
        lineTo(pt(50f, 82f).x, pt(50f, 82f).y)
        close()
    }
    val rightCheek = Path().apply {
        moveTo(pt(80f, 52f).x, pt(80f, 52f).y)
        lineTo(pt(57f, 60f).x, pt(57f, 60f).y)
        lineTo(pt(50f, 82f).x, pt(50f, 82f).y)
        close()
    }
    drawPath(leftCheek, color = inkLight)
    drawPath(rightCheek, color = inkLight)

    // Friendly eyes
    drawCircle(color = inkDark, radius = 4.2f * s, center = pt(39f, 52f))
    drawCircle(color = inkDark, radius = 4.2f * s, center = pt(61f, 52f))
    drawCircle(color = inkLight, radius = 1.4f * s, center = pt(37.8f, 50.8f))
    drawCircle(color = inkLight, radius = 1.4f * s, center = pt(59.8f, 50.8f))

    // Triangular geometric nose
    val nose = Path().apply {
        moveTo(pt(44f, 72f).x, pt(44f, 72f).y)
        lineTo(pt(56f, 72f).x, pt(56f, 72f).y)
        lineTo(pt(50f, 82f).x, pt(50f, 82f).y)
        close()
    }
    drawPath(nose, color = inkDark)
}

private fun DrawScope.drawDino(
    pt: (Float, Float) -> Offset,
    s: Float,
    inkLight: Color,
    inkDark: Color,
    warmGold: Color,
    brightGreen: Color,
) {
    // Dorsal plates along neck and back
    val plates = listOf(
        Triple(pt(42f, 27f), pt(35f, 24f), pt(41f, 34f)),
        Triple(pt(40f, 38f), pt(33f, 37f), pt(39f, 45f)),
        Triple(pt(39f, 49f), pt(32f, 50f), pt(38f, 56f)),
    )
    plates.forEach { (a, b, c) ->
        val platePath = Path().apply {
            moveTo(a.x, a.y)
            lineTo(b.x, b.y)
            lineTo(c.x, c.y)
            close()
        }
        drawPath(platePath, color = warmGold)
    }

    // Friendly geometric dinosaur silhouette (long neck + round belly + tail + two legs)
    val dinoBody = Path().apply {
        // Start at snout tip
        moveTo(pt(74f, 29f).x, pt(74f, 29f).y)
        // Top of head
        cubicTo(
            pt(74f, 19f).x, pt(74f, 19f).y,
            pt(52f, 17f).x, pt(52f, 17f).y,
            pt(44f, 25f).x, pt(44f, 25f).y,
        )
        // Back of neck down to back
        cubicTo(
            pt(38f, 33f).x, pt(38f, 33f).y,
            pt(39f, 48f).x, pt(39f, 48f).y,
            pt(35f, 57f).x, pt(35f, 57f).y,
        )
        // Sweeping tail to the left
        quadraticTo(pt(24f, 66f).x, pt(24f, 66f).y, pt(16f, 62f).x, pt(16f, 62f).y)
        quadraticTo(pt(20f, 75f).x, pt(20f, 75f).y, pt(34f, 75f).x, pt(34f, 75f).y)
        // Back leg
        lineTo(pt(34f, 86f).x, pt(34f, 86f).y)
        lineTo(pt(45f, 86f).x, pt(45f, 86f).y)
        lineTo(pt(45f, 76f).x, pt(45f, 76f).y)
        // Belly
        lineTo(pt(55f, 76f).x, pt(55f, 76f).y)
        // Front leg
        lineTo(pt(55f, 86f).x, pt(55f, 86f).y)
        lineTo(pt(66f, 86f).x, pt(66f, 86f).y)
        lineTo(pt(66f, 67f).x, pt(66f, 67f).y)
        // Chest & front of neck
        cubicTo(
            pt(66f, 54f).x, pt(66f, 54f).y,
            pt(58f, 49f).x, pt(58f, 49f).y,
            pt(58f, 39f).x, pt(58f, 39f).y,
        )
        // Jaw line to snout
        lineTo(pt(69f, 39f).x, pt(69f, 39f).y)
        quadraticTo(pt(74f, 39f).x, pt(74f, 39f).y, pt(74f, 29f).x, pt(74f, 29f).y)
        close()
    }
    drawPath(dinoBody, color = inkLight)

    // Subtle belly spots
    drawCircle(color = brightGreen.copy(alpha = 0.45f), radius = 3.5f * s, center = pt(49f, 62f))
    drawCircle(color = brightGreen.copy(alpha = 0.35f), radius = 2.4f * s, center = pt(42f, 67f))

    // Friendly eye + smile
    drawCircle(color = inkDark, radius = 3.4f * s, center = pt(57f, 27f))
    drawCircle(color = inkLight, radius = 1.2f * s, center = pt(56f, 26f))

    val smile = Path().apply {
        moveTo(pt(63f, 34f).x, pt(63f, 34f).y)
        quadraticTo(pt(68f, 37f).x, pt(68f, 37f).y, pt(72f, 34f).x, pt(72f, 34f).y)
    }
    drawPath(
        path = smile,
        color = inkDark,
        style = Stroke(width = 2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun DrawScope.drawSunburst(
    pt: (Float, Float) -> Offset,
    s: Float,
    inkLight: Color,
    inkDark: Color,
    coralRed: Color,
) {
    val center = pt(50f, 50f)
    val rayCount = 12
    val innerR = 27f * s
    val outerR = 39f * s

    // 12 crisp alternating geometric rays
    for (i in 0 until rayCount) {
        val angle = (i * 360f / rayCount) * (PI / 180.0)
        val rEnd = if (i % 2 == 0) outerR else outerR - 4f * s
        val start = Offset(
            center.x + (innerR * cos(angle)).toFloat(),
            center.y + (innerR * sin(angle)).toFloat(),
        )
        val end = Offset(
            center.x + (rEnd * cos(angle)).toFloat(),
            center.y + (rEnd * sin(angle)).toFloat(),
        )
        drawLine(
            color = inkLight,
            start = start,
            end = end,
            strokeWidth = (if (i % 2 == 0) 4.4f else 3.2f) * s,
            cap = StrokeCap.Round,
        )
    }

    // Bright bone-white solar disc
    drawCircle(color = inkLight, radius = 22f * s, center = center)

    // Rosy geometric cheeks
    drawCircle(color = coralRed.copy(alpha = 0.45f), radius = 3.4f * s, center = pt(37f, 53f))
    drawCircle(color = coralRed.copy(alpha = 0.45f), radius = 3.4f * s, center = pt(63f, 53f))

    // Friendly smiling eyes
    drawCircle(color = inkDark, radius = 2.8f * s, center = pt(42.5f, 46.5f))
    drawCircle(color = inkDark, radius = 2.8f * s, center = pt(57.5f, 46.5f))

    // Cheerful arc smile
    val smile = Path().apply {
        arcTo(
            rect = Rect(
                left = pt(42f, 48f).x,
                top = pt(42f, 48f).y,
                right = pt(58f, 60f).x,
                bottom = pt(58f, 60f).y,
            ),
            startAngleDegrees = 18f,
            sweepAngleDegrees = 144f,
            forceMoveTo = true,
        )
    }
    drawPath(
        path = smile,
        color = inkDark,
        style = Stroke(width = 2.6f * s, cap = StrokeCap.Round),
    )
}

private fun DrawScope.drawFourPointStar(
    center: Offset,
    radius: Float,
    color: Color,
) {
    val inner = radius * 0.34f
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + inner, center.y - inner)
        lineTo(center.x + radius, center.y)
        lineTo(center.x + inner, center.y + inner)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - inner, center.y + inner)
        lineTo(center.x - radius, center.y)
        lineTo(center.x - inner, center.y - inner)
        close()
    }
    drawPath(path, color = color)
}
