package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Mirroring the desktop shelf, the tint stays on the actual current item, while the temporary light
 * follows the finger, keyboard focus or pointing device.
 */
@Composable
internal fun Modifier.shelfLight(
    input: MutableInteractionSource,
    selected: Boolean,
    tile: Boolean,
): Modifier {
    val ui = glass
    if (!ui.clear) return this
    val press by input.collectIsPressedAsState()
    val hover by input.collectIsHoveredAsState()
    val focus by input.collectIsFocusedAsState()
    val contact =
        animateFloatAsState(
            if (press || hover || focus) 1f else 0f,
            if (ui.motion) spring(.83f, if (press) 810f else 280f) else snap(),
            label = "书架选中光",
        )
    val tint = if (ui.dark) Color(0xFF65E2D2) else Color(0xFF13AC9A)
    val paint = drawWithCache {
        val gloss =
            Brush.linearGradient(
                listOf(Color.White.copy(.73f), Color.Transparent, tint.copy(.55f)),
                end = Offset(size.width, size.height),
            )
        val corner = CornerRadius((if (tile) 15.dp else 18.dp).toPx())
        val stroke = Stroke(1.1.dp.toPx())
        onDrawBehind {
            val lift = contact.value.coerceIn(0f, 1f)
            if (lift <= .005f && !selected) return@onDrawBehind
            val gain = if (selected) 1f else lift
            drawRoundRect(
                if (selected) tint else Color.White,
                cornerRadius = corner,
                alpha = if (selected) .155f else gain * if (ui.dark) .12f else .47f,
            )
            drawRoundRect(gloss, cornerRadius = corner, style = stroke, alpha = gain)
        }
    }
    return if (ui.motion && tile)
        paint.graphicsLayer {
            val lift = contact.value.coerceIn(0f, 1f)
            translationY = -2.5.dp.toPx() * lift
            scaleX = 1f + .016f * lift
            scaleY = scaleX
        }
    else paint
}
