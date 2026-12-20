package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.*

/**
 * The same two pieces form a triangle and the two pause bars. The visual interpolation follows the
 * service's requested state, including headset and notification actions.
 */
@Composable
internal fun TransportSymbol(
    pause: Boolean,
    diameter: Dp,
    ink: Color = LocalContentColor.current,
    replay: Boolean = false,
    label: String? = null,
) {
    if (!glass.enabled || replay) {
        Icon(
            when {
                replay -> Icons.Rounded.Replay
                pause -> Icons.Rounded.Pause
                else -> Icons.Rounded.PlayArrow
            },
            label,
            Modifier.size(diameter),
            tint = ink,
        )
        return
    }
    val position =
        animateFloatAsState(
            if (pause) 1f else 0f,
            if (glass.motion) tween(245, easing = FastOutSlowInEasing) else snap(),
            label = "play pause transition",
        )
    val shape = remember { Path() }
    Canvas(
        Modifier.size(diameter).semantics {
            if (label != null) contentDescription = label
        }
    ) {
        val t = position.value
        val phase = 4f * t * (1f - t)
        fun blend(a: Float, b: Float) = a + (b - a) * t
        val width = size.minDimension / 32f
        val edge = Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun piece(left: Float, right: Float, topLeft: Float, topRight: Float) {
            shape.reset()
            shape.moveTo(left, topLeft)
            shape.lineTo(right, topRight)
            shape.lineTo(right, 32f - topRight)
            shape.lineTo(left, 32f - topLeft)
            shape.close()
            drawPath(shape, ink)
            drawPath(shape, ink, style = edge)
        }
        withTransform({
            scale(width, width, Offset.Zero)
            scale(1f - .102f * phase, 1f + .064f * phase, Offset(16f, 16f))
            rotate(-5f * phase, Offset(16f, 16f))
        }) {
            piece(blend(8.3f, 8.6f), blend(16.8f, 12.4f), 6.8f, blend(11.25f, 6.8f))
            piece(blend(16.4f, 19.6f), blend(25.7f, 23.4f), blend(11.12f, 6.8f), blend(16f, 6.8f))
        }
    }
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
    symbol: @Composable () -> Unit,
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
        interactionSource = source,
        modifier = Modifier.semantics { contentDescription = pressedLabel },
    ) {
        Box(
            Modifier.graphicsLayer {
                val value = amount.value
                scaleX = 1f - .11f * value
                scaleY = scaleX
                translationX = direction * value * 3.dp.toPx()
                if (abs(direction) == 1) rotationZ = 18f * direction * value
            },
            contentAlignment = Alignment.Center,
        ) {
            symbol()
        }
    }
}
