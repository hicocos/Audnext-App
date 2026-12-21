package com.audnext.reader.feature

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.*
import com.audnext.reader.domain.Book

/**
 * Record the wallpaper and a small, heavily defocused version of the reader's cover. Rendering the
 * blur before scaling keeps the filter area bounded on tablets. Nothing is saved and the image
 * loader is still the current connection's.
 */
@Composable
internal fun PlayerBackdrop(book: Book?, content: @Composable () -> Unit) {
    val ui = glass
    val tint = colors.surface
    val active =
        book != null &&
            ui.clear &&
            tint != Color.Black &&
            Build.VERSION.SDK_INT >= 31 &&
            !reader.prefs.nightPlayer
    val canvas = key(book?.itemId) { rememberGlassSource(active) }
    Box(Modifier.fillMaxSize()) {
        if (active && canvas != null) {
            val wash = if (ui.dark) .33f else .42f
            var ink by remember(book.itemId, book.cover) { mutableStateOf(tint) }
            val accent = animateColorAsState(
                ink, if (ui.animate) tween(480) else snap(), label = "播放器封面渐变",
            )
            BoxWithConstraints(
                Modifier.matchParentSize()
                    .clearAndSetSemantics {}
                    .clipToBounds()
                    .glassSource(canvas, ui.wallpaper)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            Brush.verticalGradient(
                                0f to accent.value.copy(alpha = if (ui.dark) .27f else .11f),
                                .5f to tint.copy(alpha = .17f),
                                .93f to tint.copy(alpha = .04f),
                            )
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val side = minOf(158.dp, maxHeight, maxWidth)
                val zoom = maxOf(maxHeight, maxWidth) / side.coerceAtLeast(1.dp) * 1.26f
                BookArt(
                    book,
                    Modifier.size(side)
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            alpha = .43f
                        }
                        .graphicsLayer {
                            val sigma = 24.dp.toPx()
                            renderEffect = BlurEffect(sigma, sigma, TileMode.Clamp)
                            colorFilter =
                                ColorFilter.tint(tint.copy(alpha = wash), BlendMode.SrcAtop)
                        },
                    onInk = { ink = it },
                )
            }
        }
        val env = if (canvas == null) ui else ui.copy(wallpaper = canvas)
        CompositionLocalProvider(LocalGlass provides env) { content() }
    }
}
