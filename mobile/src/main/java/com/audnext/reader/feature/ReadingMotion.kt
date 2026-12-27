package com.audnext.reader.feature

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Scroll the overview out before advancing the active list. Downward drags follow Compose's
 * normal order, with the list consuming the drag first and the overview taking the remainder.
 */
internal class AlbumScrollConnection(
    private val overview: ScrollableState,
    private val entries: ScrollableState,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y >= 0f || !overview.canScrollForward) return Offset.Zero
        return Offset(0f, -overview.dispatchRawDelta(-available.y))
    }

    // Continue a drag or fling that began on the overview into the active list.
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (available.y >= 0f || overview.canScrollForward || !entries.canScrollForward)
            return Offset.Zero
        return Offset(0f, -entries.dispatchRawDelta(-available.y))
    }
}

/** Fade just the edge with more rows. Keep the pinned directory toolbar fully opaque. */
@Composable
internal fun Modifier.readingEdges(list: LazyListState, pinned: Boolean = false): Modifier {
    if (glass.options.reduceTransparency || !glass.animate) return this
    return graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
        val depth = minOf(17.dp.toPx(), size.height * .12f)
        val shade = Color.Black.copy(alpha = .85f)
        val start = Brush.verticalGradient(listOf(shade, Color.Transparent), endY = depth)
        val end = Brush.verticalGradient(listOf(Color.Transparent, shade), endY = depth)
        val strip = Size(size.width, depth)
        onDrawWithContent {
            drawContent()
            if (depth <= 0f) return@onDrawWithContent
            val layout = list.layoutInfo
            val first = layout.visibleItemsInfo.firstOrNull()
            val last = layout.visibleItemsInfo.lastOrNull()
            val toolbar = first?.takeIf { pinned && it.key == "chapter-tools" && it.offset <= 0 }
            if (list.canScrollBackward && (!pinned || toolbar != null)) {
                val y = toolbar?.let { (it.offset + it.size).coerceAtLeast(0).toFloat() } ?: 0f
                val strength =
                    if (list.firstVisibleItemIndex == 0)
                        (list.firstVisibleItemScrollOffset / depth).coerceIn(0f, 1f)
                    else 1f
                translate(0f, y) {
                    drawRect(start, size = strip, alpha = strength, blendMode = BlendMode.DstOut)
                }
            }
            if (list.canScrollForward && last != null) {
                val strength =
                    if (last.index == layout.totalItemsCount - 1)
                        ((last.offset + last.size + layout.afterContentPadding -
                                layout.viewportEndOffset) / depth)
                            .coerceIn(0f, 1f)
                    else 1f
                translate(0f, size.height - depth) {
                    drawRect(end, size = strip, alpha = strength, blendMode = BlendMode.DstOut)
                }
            }
        }
    }
}

@Composable
internal fun Modifier.panelHeight(): Modifier =
    if (glass.animate) animateContentSize(spring(dampingRatio = 1f, stiffness = 385f)) else this

/** Keep the full paragraph laid out until the closing edge reaches the fourth line. */
@Composable
internal fun SummaryParagraph(
    text: String,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onOverflow: (Boolean) -> Unit,
) {
    val preview = 4
    val motion = glass.animate
    val transition = updateTransition(expanded, label = "简介")
    val reveal =
        transition.animateFloat(
            transitionSpec = {
                if (motion) tween(if (targetState) 310 else 215, easing = FastOutSlowInEasing)
                else snap()
            },
            label = "简介高度",
        ) {
            if (it) 1f else 0f
        }
    var collapsed by remember(text) { mutableIntStateOf(0) }
    val full = expanded || (motion && (transition.currentState || transition.isRunning))
    Text(
        text,
        modifier.clipToBounds().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val short =
                collapsed.takeIf { it > 0 }?.coerceAtMost(placeable.height) ?: placeable.height
            val height =
                if (motion && full) short + ((placeable.height - short) * reveal.value).roundToInt()
                else placeable.height
            layout(placeable.width, constraints.constrainHeight(height)) {
                placeable.placeRelative(0, 0)
            }
        },
        color = colors.onSurface.copy(alpha = .82f),
        maxLines = if (full) Int.MAX_VALUE else preview,
        overflow = TextOverflow.Ellipsis,
        fontSize = 14.sp,
        lineHeight = 24.sp,
        onTextLayout = {
            if (it.lineCount >= preview) collapsed = ceil(it.getLineBottom(preview - 1)).toInt()
            onOverflow(it.didOverflowHeight || it.lineCount > preview)
        },
    )
}
