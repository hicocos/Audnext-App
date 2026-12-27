package com.audnext.reader.feature

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

// The album's hit area is in the scrolling title layer above the centred artwork.
internal val LocalAlbumTouch = compositionLocalOf<TouchLight?> { null }

/**
 * Keep the printed image separate from its mount. The rim samples the very same centre crop the
 * reader sees, including when the artwork is the local illustration. Only the large jacket needs an
 * offscreen shader. Grid cells replay a narrow, clipped band of the existing display list.
 */
@Composable
internal fun Modifier.glassJacket(large: Boolean, jacket: JacketSource? = null): Modifier {
    val ui = glass
    if (!ui.clear) return clip(RoundedCornerShape(if (large) 21.dp else 11.dp))
    val shape = RoundedCornerShape(percent = if (large) 7 else 9)
    val art = if (LocalView.current.isHardwareAccelerated) rememberGraphicsLayer() else null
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
    val light =
        if (large && jacket != null) {
            LocalSoundLight.current?.takeIf {
                it.item == jacket.item && it.version == jacket.version
            }
        } else null
    return then(if (touch != null && overlay == null) Modifier.observeLight(touch) else Modifier)
        .then(
            if (large && jacket != null) Modifier.jacketGlow(jacket, light, ui.dark) else Modifier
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
            val effect =
                if (large && art != null && Build.VERSION.SDK_INT >= 33 && side >= 8f)
                    GlassOptics.create(
                        IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        0,
                        corner,
                        0f,
                        lip,
                        0f,
                        jacket = true,
                    )
                else null
            art?.renderEffect = effect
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
                    0f to Color.White.copy(.92f),
                    .20f to Color.White.copy(.45f),
                    .46f to Color.White.copy(.12f),
                    .75f to Color.White.copy(.37f),
                    1f to Color.White.copy(.84f),
                    end = Offset(size.width, size.height * 1.16f),
                )
            val gloss =
                Brush.verticalGradient(
                    0f to Color.White.copy(.29f),
                    .038f to Color.White.copy(.035f),
                    .080f to Color.Transparent,
                    .926f to Color.Transparent,
                    .985f to Color(0x20051830),
                    1f to Color.White.copy(.18f),
                )
            val contact = Path()
            onDrawWithContent {
                if (art != null && side > 2f * lip) {
                    art.record { this@onDrawWithContent.drawContent() }
                    drawLayer(art)
                    if (effect == null) {
                        // Android 8–12 and small covers. No readback or extra decode.
                        clipPath(inside, ClipOp.Difference) {
                            scale(1f + 2.8f * lip / side) { drawLayer(art) }
                        }
                    }
                } else drawContent()
                drawRect(gloss)
                drawPath(inside, edge, .47f, style = Stroke(hairline))
                drawRoundRect(
                    edge,
                    Offset(hairline / 2, hairline / 2),
                    Size(size.width - hairline, size.height - hairline),
                    CornerRadius((corner - hairline / 2).coerceAtLeast(0f)),
                    style = Stroke(hairline),
                )
                val amount = pressure?.value?.coerceIn(0f, 1f) ?: 0f
                if (touch != null && amount > .01f && art != null && side > 2f * lip) {
                    val at = if (overlay == null) touch.pointer else center + touch.pointer
                    val spot = minOf(side * .38f, 62.dp.toPx()) * (.65f + .35f * amount)
                    contact.reset()
                    contact.addOval(Rect(at, spot))
                    clipPath(contact) {
                        scale(1f + .067f * amount, pivot = at) { drawLayer(art) }
                        drawCircle(
                            Brush.radialGradient(
                                0f to Color.White.copy(.16f * amount),
                                .83f to Color.White.copy(.025f * amount),
                                1f to Color.White.copy(.19f * amount),
                                center = at,
                                radius = spot,
                            ),
                            spot,
                            at,
                        )
                    }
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
