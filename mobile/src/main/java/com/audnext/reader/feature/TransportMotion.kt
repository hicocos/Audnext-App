package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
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
    val symbol = when {
        replay -> R.drawable.ic_replay
        pause -> R.drawable.ic_pause
        else -> R.drawable.ic_play_arrow
    }
    ReaderIcon(symbol, label, Modifier.size(diameter), tint = ink)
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
