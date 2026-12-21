package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One outline per group. A live anchor keeps it attached during scrolling and sheet drags. */
internal class ChoiceHighlight(private val scope: CoroutineScope) {
    private var key: Any? = null
    private var anchor: LayoutCoordinates? = null
    private var move: Job? = null
    private val shift = Animatable(Offset.Zero, Offset.VectorConverter)

    private fun place(id: Any, target: LayoutCoordinates) {
        val previous = anchor
        anchor = target
        if (id == key) return
        key = id
        val offset =
            if (previous != null && previous.isAttached && previous !== target)
                target.localPositionOf(previous, Offset.Zero) + shift.value
            else Offset.Zero
        move?.cancel()
        move =
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                shift.snapTo(offset)
                if (offset != Offset.Zero) shift.animateTo(Offset.Zero, spring(.93f, 510f))
            }
    }

    @Composable
    fun Modifier.highlight(id: Any, selected: Boolean, radius: Dp): Modifier {
        if (!selected) return this
        val ink = colors.primary
        val animate = glass.animate
        return zIndex(1f)
            .then(if (animate) Modifier.onGloballyPositioned { place(id, it) } else Modifier)
            .drawWithContent {
                drawContent()
                val stroke = 1.5.dp.toPx()
                val offset = if (animate) shift.value else Offset.Zero
                val start = offset + Offset(stroke / 2, stroke / 2)
                val extent =
                    Size(
                        (size.width - stroke).coerceAtLeast(0f),
                        (size.height - stroke).coerceAtLeast(0f),
                    )
                val corner = CornerRadius(minOf(radius.toPx(), extent.height / 2))
                drawRoundRect(ink.copy(alpha = .08f), start, extent, corner)
                drawRoundRect(ink.copy(alpha = .78f), start, extent, corner, style = Stroke(stroke))
            }
    }
}

@Composable
internal fun rememberHighlight(): ChoiceHighlight {
    val scope = rememberCoroutineScope()
    return remember(scope, glass.animate) { ChoiceHighlight(scope) }
}
