@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

internal val LocalBesideItem = compositionLocalOf<String?> { null }

private val playerBesideRoutes =
    mainSections +
        HistoryTab.entries.map { it.route } +
        setOf(
            "find",
            "browse/{kind}",
            "entity/{kind}/{id}/{name}",
            "list/{id}",
            "marks",
            "downloads",
        )

/** Keep the NavHost in one composition slot when a playback starts or the device is folded. */
@Composable
internal fun BrowsingLayout(route: String?, modifier: Modifier, content: @Composable () -> Unit) {
    val r = reader
    val fold = LocalHinge.current
    val state = r.controls.display.collectAsStateWithLifecycle()
    val item by
        remember(r, state) {
            derivedStateOf { state.value.itemId?.takeIf { state.value.owner == r.id } }
        }
    val pending by
        remember(r, state) {
            derivedStateOf {
                val live = state.value
                live.owner == r.id && (live.opening || live.error != null)
            }
        }
    BoxWithConstraints(modifier) {
        val split =
            fold.split && fold.start >= 315.dp && maxWidth - fold.start - fold.width >= 315.dp
        val width =
            if (split) maxWidth - fold.start - fold.width - 8.dp
            else (maxWidth * .4f).coerceIn(328.dp, 465.dp)
        val hasSpace = split || maxWidth >= 830.dp && maxHeight >= 430.dp
        val beside = hasSpace && r.prefs.sidePlayer && route in playerBesideRoutes && !fold.tabletop
        SideEffect { r.playerBeside = beside }
        val show = beside && (item != null || pending)
        val divider = if (split) fold.width + 16.dp else 1.dp
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                CompositionLocalProvider(LocalBesideItem provides item.takeIf { show }) {
                    content()
                }
            }
            if (show) {
                if (split) Spacer(Modifier.width(divider))
                else VerticalDivider(color = colors.outlineVariant)
                val edge = if (glass.enabled) Modifier.clip(RoundedCornerShape(26.dp)) else Modifier
                Box(Modifier.width(width).fillMaxHeight().then(edge)) {
                    WidePlayer()
                }
            }
        }
    }
}

@Composable
private fun WidePlayer() {
    val r = reader
    val state by r.controls.display.collectAsStateWithLifecycle()
    val book = state.book
    val timeline = state.timeline
    if (state.owner != r.id) return
    if (timeline == null && !state.opening) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.error != null)
                StatusPanel("暂时无法播放", state.error, R.drawable.ic_headset_off, "查看播放器") {
                    r.go("player")
                }
            TextButton({ r.controls.stop() }) { Text("关闭") }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val splitDirectory = maxHeight >= 720.dp && density.fontScale <= 1.2f && state.error == null
        val panelWidth = maxWidth
        val artSize =
            if (splitDirectory) (maxHeight * .14f).coerceIn(90.dp, 164.dp)
            else (maxHeight - 420.dp).coerceIn(72.dp, minOf(248.dp, maxWidth * .7f))
        val compactArt = splitDirectory || artSize < 145.dp
        val titleInControls = state.opening && PlayerReadout(state).chapter == null
        PlayerBackdrop(book, side = true, large = !compactArt) {
            val background =
                if (colors.surface == Color.Black) Modifier.background(Color.Black)
                else if (glass.enabled) Modifier.liquid(GlassKind.Panel, 26.dp)
                else
                    Modifier.background(
                        Brush.verticalGradient(listOf(colors.surfaceContainerLow, colors.surface))
                    )
            Column(Modifier.fillMaxSize().then(background).padding(horizontal = 20.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 58.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.preparing
                            ?: if (state.finished) "播放完毕"
                            else if (state.playRequested) "正在收听" else "播放器",
                        Modifier.weight(1f),
                        color = colors.primary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.opening) Action(R.drawable.ic_close, "取消本次播放") { r.controls.stop() }
                    Action(R.drawable.ic_open_in_full, "展开播放器") { r.go("player") }
                }
                val sizeModifier =
                    if (splitDirectory) Modifier.fillMaxWidth()
                    else Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                Column(
                    sizeModifier,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (book == null) WaitingCover(artSize)
                    else if (compactArt && !titleInControls) {
                        Row(
                            Modifier.fillMaxWidth()
                                .then(
                                    if (glass.clear) Modifier.liquid(GlassKind.Banner, 20.dp)
                                    else Modifier.clip(round).background(colors.secondaryContainer)
                                )
                                .clickable { r.book(book.itemId) }
                                .padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(13.dp),
                        ) {
                            BookArt(
                                book,
                                Modifier.size(artSize.coerceAtMost(panelWidth * .31f)),
                                fitJacket = true,
                            )
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    book.title,
                                    fontSize = 19.sp,
                                    lineHeight = 25.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.onSecondaryContainer,
                                )
                                val byline = book.authorLine.ifBlank { book.narratorLine }
                                if (byline.isNotEmpty())
                                    Hint(byline, maxLines = 1, color = colors.onSecondaryContainer)
                                ProgressLine(
                                    state.positionMs,
                                    timeline?.durationMs ?: book.durationMs,
                                    Modifier.padding(top = 5.dp),
                                )
                            }
                        }
                    } else {
                        BookArt(
                            book,
                            Modifier.size(artSize).clickable { r.book(book.itemId) },
                            large = !compactArt,
                            fitJacket = true,
                        )
                        val line =
                            if (state.chapterTitle == book.title) {
                                listOf(book.authorLine, book.narratorLine)
                                    .filter(String::isNotBlank)
                                    .joinToString(" · ")
                            } else book.title
                        if (!titleInControls && line.isNotBlank())
                            Hint(line, Modifier.padding(top = 13.dp), maxLines = 1)
                    }
                    Spacer(Modifier.height(16.dp))
                    PlayerControls(state, true)
                    Spacer(Modifier.height(10.dp))
                }
                if (splitDirectory && book != null && !state.opening) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Box(Modifier.weight(1f)) {
                        ChapterDirectory(book, book.chapterPosition(r.id, state), inPlayer = true)
                    }
                }
            }
        }
    }
}
