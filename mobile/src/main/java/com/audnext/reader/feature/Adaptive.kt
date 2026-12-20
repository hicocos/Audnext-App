package com.audnext.reader.feature

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

internal data class Hinge(
    val split: Boolean = false,
    val tabletop: Boolean = false,
    val width: Dp = 0.dp,
    val height: Dp = 0.dp,
    val start: Dp = 0.dp,
    val top: Dp = 0.dp,
)

internal val LocalHinge = staticCompositionLocalOf { Hinge() }

@Composable
internal fun hinge(): Hinge {
    val activity = LocalActivity.current ?: return Hinge()
    val tracker = remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }
    val info by tracker.collectAsStateWithLifecycle(initialValue = null)
    val fold =
        info?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull { it.isSeparating } ?: return Hinge()
    return with(LocalDensity.current) {
        Hinge(
            split = fold.orientation == FoldingFeature.Orientation.VERTICAL,
            tabletop = fold.orientation == FoldingFeature.Orientation.HORIZONTAL,
            width = fold.bounds.width().toDp(),
            height = fold.bounds.height().toDp(),
            start = fold.bounds.left.toDp(),
            top = fold.bounds.top.toDp(),
        )
    }
}

/** Two independently scrollable pages. Use the physical seam on a separating fold. */
@Composable
internal fun SplitReader(
    modifier: Modifier = Modifier,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    val hinge = LocalHinge.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val gap = if (hinge.split) hinge.width + 18.dp else 14.dp
        val leftWidth =
            if (hinge.split) (hinge.start - 9.dp).coerceIn(0.dp, maxWidth * .63f)
            else (maxWidth * .45f).coerceAtMost(480.dp)
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) {
            Box(Modifier.width(leftWidth).fillMaxHeight()) { left() }
            Box(Modifier.width(gap).fillMaxHeight(), contentAlignment = Alignment.Center) {
                if (!hinge.split) VerticalDivider(color = colors.outlineVariant)
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { right() }
        }
    }
}
