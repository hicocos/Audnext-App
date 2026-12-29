package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

internal val LocalAlbumTouch = compositionLocalOf<TouchLight?> { null }

/** The same diagonal as Desktop's moving lens. At either endpoint no part touches the print. */
internal fun DrawScope.jacketSweep(phase: Float) {
    if (phase <= 0f || phase >= 1f || size.isEmpty()) return
    val slope = .46f * size.width / size.height
    val x = (-.26f + 1.98f * phase) * size.width
    val band = size.width * .235f
    val start = Offset(x - band, 0f)
    val delta = 2f * band / (1f + slope * slope)
    val warm = Color(0xfffffff2)
    drawRect(
        Brush.linearGradient(
            0f to Color.Transparent,
            .24f to warm.copy(.028f),
            .39f to warm.copy(.17f),
            .50f to warm.copy(.048f),
            .635f to warm.copy(.045f),
            .66f to warm.copy(.15f),
            .685f to warm.copy(.038f),
            1f to Color.Transparent,
            start = start,
            end = start + Offset(delta, delta * slope),
        )
    )
}

/**
 * The image loader owns the print. The lens reuses those pixels, without recording the composable
 * again, creating a per-cover render target, or sampling text from the page.
 */
@Composable
internal fun Modifier.glassJacket(
    large: Boolean,
    jacket: JacketSource? = null,
    print: ImageBitmap? = null,
    shelf: Boolean = false,
): Modifier {
    val ui = glass
    if (!ui.clear) return clip(RoundedCornerShape(if (large) 21.dp else 11.dp))
    val shape = RoundedCornerShape(percent = if (large) 7 else 9)
    val overlay = LocalAlbumTouch.current
    val touch = if (ui.motion) overlay ?: remember { TouchLight() } else null
    val pressure =
        if (touch != null)
            animateFloatAsState(
                if (touch.pressed) 1f else 0f,
                spring(.82f, if (touch.pressed) 510f else 235f),
                label = "封面反光",
            )
        else null
    val player = if (ui.motion && large && overlay == null) LocalPlayerMotion.current else null
    val flying = overlay != null && LocalJacketTransition.current?.visit != null
    val arrival =
        if (overlay != null && print != null && ui.motion && !flying) {
            val band = remember(overlay) { Animatable(0f) }
            LaunchedEffect(band) { band.animateTo(1f, tween(540, easing = LinearOutSlowInEasing)) }
            band
        } else null
    val light =
        if (large && jacket != null) {
            LocalSoundLight.current?.takeIf {
                it.item == jacket.item && it.version == jacket.version
            }
        } else null
    return then(if (touch != null && overlay == null) Modifier.observeLight(touch) else Modifier)
        .then(
            if (large && jacket != null && colors.surface != Color.Black)
                Modifier.jacketGlow(jacket, light, ui.dark)
            else Modifier
        )
        .shadow(
            if (large) 10.dp else 3.dp,
            shape,
            clip = false,
            ambientColor = Color(0xBA122C48),
            spotColor = Color(0xD306223E),
        )
        .clip(shape)
        .drawWithCache {
            val side = size.minDimension.coerceAtLeast(1f)
            val corner = side * if (large) .07f else .09f
            val lip = (side * .022f).coerceIn(1.4.dp.toPx(), 5.4.dp.toPx())
            val hairline = minOf(.82.dp.toPx(), lip * .48f)
            val inside =
                Path().apply {
                    if (side > 2f * lip)
                        addRoundRect(
                            RoundRect(
                                Rect(Offset.Zero, size).deflate(lip),
                                CornerRadius((corner - lip).coerceAtLeast(0f)),
                            )
                        )
                }
            val edge =
                Brush.linearGradient(
                    0f to Color.White.copy(.95f),
                    .21f to Color.White.copy(.47f),
                    .46f to Color.White.copy(.11f),
                    .75f to Color.White.copy(.38f),
                    1f to Color.White.copy(.87f),
                    end = Offset(size.width, size.height * 1.16f),
                )
            val gloss =
                Brush.verticalGradient(
                    0f to Color.White.copy(.26f),
                    .042f to Color.White.copy(.03f),
                    .084f to Color.Transparent,
                    .91f to Color.Transparent,
                    .985f to Color(0x21051830),
                    1f to Color.White.copy(.18f),
                )
            val spine =
                Brush.horizontalGradient(
                    0f to Color(0x34011326),
                    .21f to Color(0x18FFFFFF),
                    .48f to Color(0x34011326),
                    .69f to Color(0x26FFFFFF),
                    1f to Color.Transparent,
                    endX = side * .099f,
                )
            val fitted =
                if (print == null || size.isEmpty()) Size.Zero
                else {
                    val sx = size.width / print.width
                    val sy = size.height / print.height
                    val scale = if (shelf) minOf(sx, sy) else maxOf(sx, sy)
                    Size(print.width * scale, print.height * scale)
                }
            val start = size.center - fitted.center
            val imageSize = IntSize(fitted.width.roundToInt(), fitted.height.roundToInt())
            val offset = IntOffset(start.x.roundToInt(), start.y.roundToInt())
            val mesh =
                if (touch != null && !fitted.isEmpty())
                    GlassMesh(fitted, (side / 25f).coerceAtLeast(2f))
                else null
            onDrawWithContent {
                if (size.isEmpty()) return@onDrawWithContent
                drawContent()
                val amount = pressure?.value?.coerceIn(0f, 1f) ?: 0f
                val phase = arrival?.value ?: player?.amount ?: 0f
                val at =
                    when {
                        touch == null -> center
                        overlay != null -> center + touch.pointer
                        else -> touch.pointer
                    }
                val spot = minOf(side * .46f, 88.dp.toPx()) * (.65f + .35f * amount)
                if (
                    print != null &&
                        side > 2f * lip &&
                        !print.asAndroidBitmap().isRecycled &&
                        imageSize.width > 0 &&
                        imageSize.height > 0
                ) {
                    if (mesh != null && (amount > .01f || phase > 0f && phase < 1f)) {
                        translate(start.x, start.y) {
                            mesh.draw(this, print, at - start, spot, amount, phase)
                        }
                    }
                    // Return neighbouring colours into the thin polished rim.
                    clipPath(inside, ClipOp.Difference) {
                        scale(1f + 2.8f * lip / side) {
                            drawImage(print, dstOffset = offset, dstSize = imageSize)
                        }
                    }
                }
                if (shelf) drawRect(spine)
                drawRect(gloss)
                jacketSweep(phase)
                drawPath(inside, edge, .47f, style = Stroke(hairline))
                drawRoundRect(
                    edge,
                    Offset(hairline / 2, hairline / 2),
                    Size(size.width - hairline, size.height - hairline),
                    CornerRadius((corner - hairline / 2).coerceAtLeast(0f)),
                    style = Stroke(hairline),
                )
                if (amount > .01f && at.isFinite) {
                    val sheen = at - Offset(spot * .17f, spot * .17f)
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color.White.copy(.16f * amount),
                            .42f to Color.White.copy(.065f * amount),
                            1f to Color.Transparent,
                            center = sheen,
                            radius = spot,
                        ),
                        spot,
                        sheen,
                    )
                    drawRoundRect(
                        Brush.radialGradient(
                            listOf(Color.White.copy(amount), Color.Transparent),
                            at,
                            spot * 1.5f,
                        ),
                        cornerRadius = CornerRadius(corner),
                        style = Stroke(lip * 1.3f),
                    )
                }
            }
        }
}
