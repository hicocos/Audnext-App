package com.audnext.reader.feature

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import com.audnext.reader.domain.Book
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal class BannerLayout(width: Dp, val font: Float) {
    val narrow = width < 500.dp
    val inset = if (narrow) 14.dp else 20.dp
    val gap = if (narrow) 12.dp else 18.dp
    val cover = (width * if (narrow) .24f else .19f).coerceIn(58.dp, 125.dp)
    private val free = width - inset * 2 - cover - gap
    val end =
        minOf(
                width * if (narrow) .265f else .38f,
                free - 136.dp * font.coerceIn(1f, 1.3f),
            )
            .coerceAtLeast(0.dp)
    val textWidth = free - end
    val textEnd = 1f - (end + inset) / width.coerceAtLeast(1.dp)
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
        val badgeWidth = 42.dp + (if (books.size < 10) 26.dp else 42.dp) * layout.font
        if (layout.end + layout.inset >= badgeWidth + 9.dp) {
            val index = pager.currentPage.coerceIn(0, books.lastIndex)
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 5.dp)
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
                            tint = Color(0xB609283B),
                            source = null,
                            reactive = true,
                        )
                        .padding(start = 11.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        "${index + 1} / ${books.size}",
                        color = Color.White,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    ReaderIcon(
                        R.drawable.ic_chevron_right,
                        null,
                        Modifier.size(15.dp),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

/** The title zone stays dark, even if the actual cover is white or very bright. */
internal fun bayInk(pigment: Color, night: Boolean): Color {
    val base = Color(0xFF103C48)
    val gain = if (night) .82f else 1f
    fun channel(b: Float, c: Float) = (b + (.04f + c * .28f - b) * .81f * pigment.alpha) * gain
    return Color(
        channel(base.red, pigment.red),
        channel(base.green, pigment.green),
        channel(base.blue, pigment.blue),
    )
}

@Composable
internal fun HarborBanner(book: Book, content: @Composable RowScope.(Dp) -> Unit) {
    val jacket = rememberJacket(book, large = true)
    val tones = key(jacket) { jacketColors(jacket) }
    val ui = glass
    val scene = rememberGlassSource()
    val palette =
        colors.copy(
            primary = Color(0xFF9DF2DF),
            onPrimary = Color(0xFF083C3B),
            onPrimaryContainer = Color.White,
            onSurfaceVariant = Color(0xFFE0F2F8),
        )
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .shadow(5.dp, RoundedCornerShape(22.dp), clip = true)
            .liquid(GlassKind.Panel, radius = 22.dp, tint = Color.Transparent)
    ) {
        val layout = BannerLayout(maxWidth, LocalDensity.current.fontScale)
        val narrow = layout.narrow
        val image =
            ImageBitmap.imageResource(if (narrow) R.drawable.cove else R.drawable.lighthouse)
        val inset = layout.inset
        val fade = (layout.textEnd - if (narrow) .035f else .07f).coerceIn(.39f, .90f)
        Box(
            Modifier.matchParentSize().glassSource(scene).drawWithCache {
                val sky = bayInk(tones.upper.value, ui.dark)
                val sea = bayInk(tones.lower.value, ui.dark)
                // Pin the lighthouse near the right edge. On a phone keep the
                // sun above the action row. Never stretch the circular sun.
                val aspect = image.width.toFloat() / image.height
                val artWidth =
                    if (narrow) maxOf(size.width * .57f, size.height * aspect)
                    else size.height * aspect
                val artHeight = artWidth / aspect
                val left =
                    if (narrow) size.width * .94f - artWidth * .70f
                    else size.width - artWidth * .96f
                val top = (size.height - artHeight) * .51f
                val base = Brush.verticalGradient(listOf(sky, sea))
                val start =
                    maxOf(left / size.width.coerceAtLeast(1f), fade - .15f).coerceIn(0f, .91f)
                val mid = maxOf(start, fade)
                val reach = minOf(if (narrow) .132f else .205f, 1f - mid)
                val shade =
                    Brush.horizontalGradient(
                        0f to sky,
                        start to sky,
                        mid to sky.copy(.87f),
                        mid + reach * .31f to sky.copy(.68f),
                        mid + reach * .79f to sky.copy(.10f),
                        mid + reach to sky.copy(0f),
                    )
                val bottom =
                    Brush.verticalGradient(
                        0f to sea.copy(0f),
                        .69f to sea.copy(0f),
                        1f to sea.copy(if (narrow) .64f else .24f),
                    )
                onDrawBehind {
                    drawRect(base)
                    drawImage(
                        image,
                        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                        dstSize = IntSize(artWidth.roundToInt(), artHeight.roundToInt()),
                        filterQuality = FilterQuality.Low,
                        alpha = if (ui.dark) .84f else 1f,
                    )
                    drawRect(shade)
                    drawRect(bottom)
                }
            }
        )
        CompositionLocalProvider(
            LocalJacket provides jacket,
            LocalGlass provides ui.copy(wallpaper = scene, softWallpaper = null),
        ) {
            MaterialTheme(colorScheme = palette) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(
                            start = inset,
                            end = inset + layout.end,
                            top = 16.dp,
                            bottom = 16.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(layout.gap),
                ) {
                    content(layout.cover)
                }
            }
        }
    }
}
