package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import kotlin.math.*

@Composable
internal fun TransportSymbol(
    pause: Boolean,
    diameter: Dp,
    ink: Color = LocalContentColor.current,
    replay: Boolean = false,
    label: String? = null,
) {
    if (!glass.clear || replay) {
        val symbol =
            when {
                replay -> R.drawable.ic_replay
                pause -> R.drawable.ic_pause
                else -> R.drawable.ic_play_arrow
            }
        ReaderIcon(symbol, label, Modifier.size(diameter), tint = ink)
        return
    }
    val shape =
        animateFloatAsState(
            if (pause) 1f else 0f,
            if (glass.motion) tween(225) else snap(),
            label = "播放与暂停",
        )
    // The two rounded trapezoids share a diagonal at rest. Separating them
    // forms the pause bars without replacing the accessible button.
    Spacer(
        Modifier.size(diameter)
            .semantics { if (label != null) contentDescription = label }
            .drawWithCache {
                val path = Path()
                onDrawBehind {
                    val p = shape.value.coerceIn(0f, 1f)
                    val factor = size.minDimension / 23f * (1f - .424f * p * (1f - p))
                    val stroke = Stroke(2f * (1.86f + .60f * p), join = StrokeJoin.Round)
                    fun between(from: Float, to: Float) = from + (to - from) * p
                    fun piece(left: Float, right: Float, a: Float, b: Float, x: Float) {
                        val x1 = between(left, x - .48f)
                        val x2 = between(right, x + .48f)
                        val y1 = between(a, 6.35f)
                        val y2 = between(b, 6.35f)
                        path.reset()
                        path.moveTo(x1, -y1)
                        path.lineTo(x2, -y2)
                        path.lineTo(x2, y2)
                        path.lineTo(x1, y1)
                        path.close()
                        drawPath(path, ink)
                        drawPath(path, ink, style = stroke)
                    }
                    withTransform({
                        translate(center.x, center.y)
                        scale(factor, factor, androidx.compose.ui.geometry.Offset.Zero)
                    }) {
                        piece(-5.35f, .55f, 7.15f, 3.88f, -5.03f)
                        piece(.55f, 7.50f, 3.88f, .02f, 5.03f)
                    }
                }
            }
    )
}

/** A single reflection travels around the button when play or pause is acknowledged. */
@Composable
internal fun Modifier.transportReflection(pause: Boolean, color: Color): Modifier {
    if (!glass.motion) return this
    val progress = remember { Animatable(1f) }
    var prior by remember { mutableStateOf(pause) }
    LaunchedEffect(pause) {
        if (prior != pause) {
            prior = pause
            progress.snapTo(0f)
            progress.animateTo(1f, tween(485, easing = LinearOutSlowInEasing))
        }
    }
    return drawWithContent {
        val f = progress.value
        val r = size.minDimension / 2f
        if (f < 1f) {
            val energy = sin(PI.toFloat() * f)
            drawCircle(color.copy(alpha = .17f * energy), r * (1f + .22f * f))
        }
        drawContent()
        if (f < 1f) {
            val energy = sin(PI.toFloat() * f).coerceIn(0f, 1f)
            val border = 1.5.dp.toPx()
            rotate(-110f + 245f * f) {
                drawCircle(
                    brush =
                        Brush.sweepGradient(
                            0f to Color.Transparent,
                            .11f to Color.White.copy(alpha = .84f * energy),
                            .19f to Color.Transparent,
                            1f to Color.Transparent,
                        ),
                    radius = (r - border).coerceAtLeast(0f),
                    style = Stroke(border),
                )
            }
        }
    }
}

@Composable
internal fun TransportAction(
    action: () -> Unit,
    pressedLabel: String,
    direction: Int,
    enabled: Boolean,
    symbol: @Composable (MutableInteractionSource) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val movement = glass.motion
    val amount =
        animateFloatAsState(
            if (pressed && movement) 1f else 0f,
            if (!movement) snap() else spring(.59f, if (pressed) 740f else 365f),
            label = "transport press",
        )
    IconButton(
        onClick = action,
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier.semantics { contentDescription = pressedLabel },
    ) {
        Box(
            Modifier.graphicsLayer {
                val value = amount.value
                scaleX = 1f - .11f * value
                scaleY = scaleX
                translationX = direction * value * 3.dp.toPx()
            },
            contentAlignment = Alignment.Center,
        ) {
            symbol(source)
        }
    }
}

/**
 * A single moving light connects the five actions. The individual buttons retain their own
 * semantics and hit testing.
 */
@Composable
internal fun Modifier.transportLight(): Modifier {
    if (!glass.clear || !glass.motion) return this
    val light = remember { TouchLight() }
    val glow =
        animateFloatAsState(
            if (light.pressed) 1f else 0f,
            spring(.79f, if (light.pressed) 800f else 180f),
            label = "播放键组高光",
        )
    val tint = colors.primary
    return observeLight(light).drawWithCache {
        val radius = size.height.coerceAtLeast(1f) * .89f
        val cap = CornerRadius(size.height / 2f)
        onDrawWithContent {
            val amount = glow.value.coerceIn(0f, 1f)
            val x = light.pointer.x.coerceIn(0f, size.width)
            if (amount > .01f) {
                drawRect(
                    Brush.radialGradient(
                        listOf(Color.White.copy(.48f), tint.copy(.16f), Color.Transparent),
                        Offset(x, size.height * .27f),
                        radius,
                    ),
                    alpha = amount,
                )
            }
            drawContent()
            if (amount > .01f) {
                drawRoundRect(
                    Brush.radialGradient(
                        listOf(Color.White, Color.Transparent),
                        Offset(x, 0f),
                        radius,
                    ),
                    cornerRadius = cap,
                    alpha = amount,
                    style = Stroke(3.5.dp.toPx()),
                )
            }
        }
    }
}
