package com.audnext.reader.feature

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import com.audnext.reader.domain.Book
import kotlin.math.*
import kotlinx.coroutines.launch

internal class BannerLayout(width: Dp, val font: Float) {
    val narrow = width < 500.dp
    val inset = if (narrow) 14.dp else 20.dp
    val gap = if (narrow) 12.dp else 18.dp
    val cover = (width * if (narrow) .24f else .19f).coerceIn(58.dp, 125.dp)
    private val free = width - inset * 2 - cover - gap
    val end =
        minOf(
                width * if (narrow) .205f else .33f,
                free - 152.dp * font.coerceIn(1f, 1.3f),
            )
            .coerceAtLeast(0.dp)
    val textWidth = free - end
    val textEnd = 1f - (end + inset) / width.coerceAtLeast(1.dp)

    // The counter shares the bottom row with the player and pause buttons.
    fun fitsCounter(count: Int): Boolean {
        val playback = 86.dp + 42.dp * font.coerceAtLeast(1f)
        val counter = 36.dp + (if (count < 10) 26.dp else 42.dp) * font
        return free + inset >= playback + counter + 12.dp
    }
}

/** Swiping changes the featured artwork only. Playback still requires an explicit tap. */
@Composable
internal fun ContinueCarousel(books: List<Book>, pager: PagerState) {
    val scope = rememberCoroutineScope()
    val motion = glass.motion
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val layout = BannerLayout(maxWidth, LocalDensity.current.fontScale)
        // Reserve two lines only when one of the titles needs them. A change of
        // book should not push the shortcuts and first row of covers down.
        val measurer = rememberTextMeasurer()
        val titleStyle = LocalTextStyle.current.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold)
        val available = with(LocalDensity.current) { layout.textWidth.roundToPx() }
        val lines =
            remember(books, available, measurer, titleStyle) {
                if (
                    books.any {
                        it.title.length > 100 ||
                            measurer
                                .measure(it.title, titleStyle, softWrap = false, maxLines = 1)
                                .size
                                .width > available
                    }
                )
                    2
                else 1
            }
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth(),
            key = { books[it].itemId },
            pageSpacing = 12.dp,
        ) { page ->
            ContinueCard(books[page], lines)
        }
        if (!pager.isScrollInProgress && layout.fitsCounter(books.size)) {
            val index = pager.currentPage.coerceIn(0, books.lastIndex)
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 16.dp)
                    .sizeIn(minWidth = 56.dp, minHeight = 48.dp)
                    .semantics { stateDescription = "第 ${index + 1} 本，共 ${books.size} 本" }
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "查看下一本续听",
                    ) {
                        val next = (index + 1) % books.size
                        scope.launch {
                            if (motion && next != 0) pager.animateScrollToPage(next)
                            else pager.scrollToPage(next)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.liquid(
                            GlassKind.Tinted,
                            tint = colors.surfaceContainerHigh,
                            source = null,
                            reactive = true,
                        )
                        .padding(start = 11.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        "${index + 1} / ${books.size}",
                        color = colors.onSurface,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    ReaderIcon(
                        R.drawable.ic_chevron_right,
                        null,
                        Modifier.size(15.dp),
                        tint = colors.onSurface,
                    )
                }
            }
        }
    }
}

/** Keep the text on the app surface. Only the wave at the trailing edge borrows cover colours. */
internal fun bannerPaper(surface: Color, container: Color): Color =
    if (surface == Color.Black) surface else lerp(surface, container, .17f)

@Composable
internal fun ListeningBanner(book: Book, content: @Composable RowScope.(Dp) -> Unit) {
    val jacket = rememberJacket(book, large = true)
    val tones = key(jacket) { jacketColors(jacket) }
    val ui = glass
    val scene = rememberGlassSource(ui.wallpaper != null)
    val paper = bannerPaper(colors.surface, colors.primaryContainer)
    val accent = colors.primary
    BoxWithConstraints(
        Modifier.fillMaxWidth().liquid(GlassKind.Panel, radius = 24.dp, tint = paper)
    ) {
        val layout = BannerLayout(maxWidth, LocalDensity.current.fontScale)
        val inset = layout.inset
        val light =
            LocalSoundLight.current?.takeIf {
                it.item == book.itemId && it.version == book.mediaVersionId
            }
        Box(
            Modifier.matchParentSize().glassSource(scene).drawWithCache {
                fun highlight(color: Color) =
                    lerp(accent, color.copy(alpha = 1f), color.alpha * .28f)
                val upper = highlight(tones.upper.value)
                val lower = highlight(tones.lower.value)
                val w = size.width
                val h = size.height
                val x = w * layout.textEnd
                val reach = (w - x).coerceAtLeast(1f)
                val lightCenter = Offset(w * .985f, h * .38f)
                val base =
                    Brush.horizontalGradient(
                        0f to paper.copy(alpha = .72f),
                        layout.textEnd to paper.copy(alpha = .55f),
                        1f to paper.copy(alpha = .15f),
                    )
                val glow =
                    Brush.radialGradient(
                        listOf(upper.copy(.22f), lower.copy(.09f), Color.Transparent),
                        lightCenter,
                        reach * 1.05f,
                    )
                val trace =
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        .32f to upper.copy(.32f),
                        .72f to accent.copy(.68f),
                        1f to lower.copy(.51f),
                        startX = x,
                        endX = w,
                    )
                // Offset curves share the same crests. Only the narrow
                // highlight moves with the current book's measured output.
                val waves =
                    List(11) { i ->
                        val step = (i - 5) / 5f
                        Path().apply {
                            moveTo(x - .29f * reach, h * (.58f - .14f * step))
                            cubicTo(
                                x + .22f * reach,
                                h * (.69f + .14f * step),
                                x + .26f * reach,
                                h * (.08f + .18f * step),
                                x + .57f * reach,
                                h * (.39f - .02f * step),
                            )
                            cubicTo(
                                x + .72f * reach,
                                h * (.55f - .18f * step),
                                x + .86f * reach,
                                h * (.65f - .16f * step),
                                x + 1.16f * reach,
                                h * (.17f + .23f * step),
                            )
                        }
                    }
                val thin = Stroke(.63.dp.toPx())
                val crest = Stroke(1.45.dp.toPx())
                val visible = (layout.end.toPx() / 54.dp.toPx()).coerceIn(0f, 1f)
                onDrawBehind {
                    drawRect(base)
                    drawRect(glow)
                    if (visible > .01f) {
                        val level = light?.intensity ?: 0f
                        scale(1f, 1f + .18f * level, lightCenter) {
                            waves.forEachIndexed { i, path ->
                                val major = i == 3 || i == 8
                                drawPath(
                                    path,
                                    trace,
                                    visible * if (major) .86f else .52f,
                                    style = if (major) crest else thin,
                                )
                            }
                        }
                    }
                }
            }
        )
        CompositionLocalProvider(
            LocalJacket provides jacket,
            LocalGlass provides ui.copy(wallpaper = scene, softWallpaper = null),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = inset, end = inset + layout.end, top = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(layout.gap),
            ) {
                content(layout.cover)
            }
        }
    }
}
