@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.domain.*
import java.time.LocalDate
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DiscoverSelection(val carousel: List<Book>, val suggested: List<Book>)

internal fun discoverSelection(items: List<Book>, seed: Int): DiscoverSelection {
    val shuffled =
        items
            .distinctBy { it.itemId }
            .chunked(30)
            .flatMapIndexed { i, page -> page.shuffled(Random(seed + i)) }

    // Keep the first pick and a stable strip from the first page. Small libraries
    // can reuse books so the reader can still switch cards above a full row.
    val stripSize = (shuffled.size / 2).coerceIn(3, 12)
    val suggested = shuffled.take(1 + stripSize).drop(1)
    val carousel =
        if (shuffled.size <= 1 + stripSize) shuffled
        else shuffled.take(1) + shuffled.drop(1 + stripSize)
    return DiscoverSelection(carousel, suggested)
}

/**
 * A browsable selection from the reader's authorized catalog. No query or listening data is sent to
 * another service. The daily shuffle stays stable when more pages arrive.
 */
@Composable
fun DiscoverScreen() {
    val r = reader
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val library = r.prefs.libraryId
    val name = r.libraries.firstOrNull { it.libraryId == library }?.name ?: "全部书库"
    var chooseLibrary by remember { mutableStateOf(false) }
    var refresh by rememberSaveable { mutableIntStateOf(0) }
    val books =
        pages(
            "browse-books",
            library,
            refresh = listOf(network, refresh, r.listeningSignal),
            identity = Book::itemId,
        ) { cursor ->
            check(network != null) { "网络未连接" }
            r.api.books(
                library = library,
                availability = "available",
                audio = true,
                listening = "not_started",
                limit = 30,
                cursor = cursor,
            )
        }
    val other =
        pages(
            "browse-all",
            library,
            refresh = listOf(network, refresh, r.listeningSignal),
            identity = Book::itemId,
        ) { cursor ->
            check(network != null) { "网络未连接" }
            r.api.books(
                library = library,
                availability = "available",
                audio = true,
                limit = 30,
                cursor = cursor,
            )
        }
    val offline =
        network == null ||
            (books.error != null &&
                other.error != null &&
                books.items.isEmpty() &&
                other.items.isEmpty())
    val saved = r.availableInLibrary
    val local =
        pages("browse-local", library, refresh = saved to offline, identity = Book::itemId) {
            Page(
                if (offline)
                    withContext(Dispatchers.Default) {
                        saved.filter { it.valid() }.map { it.book() }
                    }
                else emptyList()
            )
        }
    val source =
        when {
            offline -> local
            books.items.isNotEmpty() || !books.initialized && books.busy -> books
            else -> other
        }
    val today = remember(r.foregroundGeneration, refresh) { LocalDate.now().toEpochDay().toInt() }
    val seed = today xor r.id.hashCode() xor library.hashCode()
    val selection = remember(source.items, seed) { discoverSelection(source.items, seed) }
    val suggested = selection.suggested
    // The lazy column can retain the previous pager callbacks for a frame. Read
    // the count, keys and cards from the same state as pages arrive or disappear.
    val candidates by key(source, today) { rememberUpdatedState(selection.carousel) }
    val carousel = key(source, today) { rememberPagerState { candidates.size } }
    val scope = rememberCoroutineScope()
    val index = carousel.currentPage.coerceIn(0, candidates.lastIndex.coerceAtLeast(0))
    val featured = candidates.getOrNull(index) ?: candidates.firstOrNull()
    LaunchedEffect(featured, library) {
        if (r.nav.currentDestination?.route == "discover") r.suggestedTitle = featured
    }
    val more =
        remember(other.items, source.items, seed, books.busy) {
            if (books.busy && !books.initialized && candidates.isEmpty())
                return@remember emptyList<Book>()
            val used = source.items.map { it.itemId }.toSet()
            other.items
                .filterNot { it.itemId in used }
                .distinctBy { it.itemId }
                .shuffled(Random(seed))
                .take(6)
        }
    LaunchedEffect(source, index, candidates.size) {
        if (
            candidates.isNotEmpty() &&
                index >= candidates.size - 3 &&
                source.cursor != null &&
                source.error == null
        )
            source.more()
    }
    Column(Modifier.fillMaxSize()) {
        Header("发现", false) {
            Action(R.drawable.ic_search, "找书") { r.search() }
            if (offline) {
                if (saved.isNotEmpty()) TextButton({ r.go("downloads") }) { Text("本机下载") }
            } else
                TextButton({ chooseLibrary = true }) {
                    Text(
                        name,
                        Modifier.widthIn(max = 150.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReaderIcon(R.drawable.ic_expand_more, null, Modifier.size(18.dp))
                }
        }
        PullToRefreshBox(
            refresh > 0 && source.busy && (source.cursor == null || source.items.isEmpty()),
            onRefresh = {
                refresh++
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = sectionList("discover"),
                contentPadding =
                    PaddingValues(
                        start = indent,
                        end = indent,
                        top = 6.dp,
                        bottom = 26.dp + LocalDockInset.current,
                    ),
            ) {
                if (offline)
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Hint(
                                if (saved.isEmpty()) "网络未连接" else "从本机下载中挑一本听",
                                Modifier.weight(1f),
                            )
                            TextButton({ refresh++ }) { Text("重新连接") }
                        }
                    }
                if (featured != null)
                    item(key = "pick") {
                        val motion = glass.animate
                        val multiple = candidates.size > 1
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            HorizontalPager(
                                carousel,
                                pageSpacing = 8.dp,
                                key = { candidates.getOrNull(it)?.itemId ?: it },
                                modifier = Modifier.fillMaxWidth().panelHeight(),
                            ) { page ->
                                val book = candidates.getOrNull(page) ?: return@HorizontalPager
                                val card =
                                    if (motion && multiple)
                                        Modifier.graphicsLayer {
                                            // A refresh can remove a page before its last draw.
                                            if (page !in 0 until carousel.pageCount)
                                                return@graphicsLayer
                                            val proximity =
                                                abs(carousel.getOffsetDistanceInPages(page))
                                                    .coerceAtMost(1f)
                                            scaleX = 1f - .075f * proximity
                                            scaleY = scaleX
                                            alpha = 1f - .24f * proximity
                                        }
                                    else Modifier
                                Spotlight(book, multiple, offline, card) {
                                    scope.launch {
                                        val count = carousel.pageCount
                                        if (count <= 1) return@launch
                                        val target = (page + 1) % count
                                        if (!motion || (target == 0 && count > 4))
                                            carousel.scrollToPage(target)
                                        else
                                            carousel.animateScrollToPage(
                                                target,
                                                animationSpec = spring(.94f, 328f),
                                            )
                                    }
                                }
                            }
                            if (multiple) CarouselDots(carousel)
                        }
                    }
                else if (source.busy)
                    item {
                        Box(
                            Modifier.fillMaxWidth()
                                .height(185.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(colors.surfaceContainerLow),
                            contentAlignment = Alignment.Center,
                        ) {
                            Pending("正在挑选书籍")
                        }
                    }
                else if (offline)
                    item {
                        StatusPanel(
                            "本机没有可离线播放的书",
                            "连接书库后可以浏览作品和下载音频。",
                            R.drawable.ic_cloud_off,
                            "查看下载",
                        ) {
                            r.go("downloads")
                        }
                    }
                else
                    item {
                        StatusPanel("当前书库还没有可听书籍", action = "切换书库") { chooseLibrary = true }
                    }
                if (!offline)
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 17.dp, bottom = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BrowseButton(
                                SearchScope.Authors,
                                R.drawable.ic_edit_note,
                                colors.primary,
                            )
                            BrowseButton(SearchScope.Narrators, R.drawable.ic_mic, colors.tertiary)
                        }
                    }
                if (suggested.isNotEmpty())
                    item {
                        Spacer(Modifier.height(7.dp))
                        val label =
                            when {
                                offline -> "更多离线书籍"
                                source === books -> "还没听过"
                                else -> "换个故事"
                            }
                        Section(label, "查看全部") {
                            if (offline) r.go("downloads")
                            else r.go(if (source === books) "browse/unheard" else "browse/catalog")
                        }
                        key(source, today) { BookStrip(suggested) }
                    }
                if (!offline && more.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(12.dp))
                        Section("书库漫游", "全部书目") { r.go("browse/catalog") }
                    }
                    items(more, key = { it.itemId }) { book ->
                        BookRow(book, play = { r.play(book.itemId) })
                    }
                }
                if (!offline && more.isEmpty() && featured != null)
                    item {
                        Spacer(Modifier.height(12.dp))
                        RowItem(R.drawable.ic_auto_stories, "浏览全部书目", name) {
                            r.go("browse/catalog")
                        }
                    }
            }
        }
    }
    if (chooseLibrary) LibraryPicker { chooseLibrary = false }
}

@Composable
private fun RowScope.BrowseButton(scope: SearchScope, @DrawableRes icon: Int, tint: Color) {
    val r = reader
    val kind = requireNotNull(scope.entityKind)
    BoxWithConstraints(
        Modifier.weight(1f)
            .then(
                if (glass.enabled) Modifier.liquid(GlassKind.Control, 18.dp, reactive = true)
                else Modifier.clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerLow)
            )
            .clickable { r.go("browse/$kind") }
            .heightIn(min = 55.dp)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val label = scope.label
        if (maxWidth < 32.dp + 43.dp * fontScale) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ReaderIcon(icon, null, Modifier.size(21.dp), tint = tint)
                Text(
                    label,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        } else
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderIcon(icon, null, Modifier.size(22.dp), tint = tint)
                Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1)
            }
    }
}

@Composable
private fun CarouselDots(pager: PagerState) {
    val active = colors.primary
    val rest = colors.onSurface.copy(alpha = .20f)
    val motion = glass.animate
    Canvas(Modifier.width(106.dp).height(19.dp)) {
        val count = pager.pageCount
        if (count <= 1) return@Canvas
        val at = pager.currentPage + if (motion) pager.currentPageOffsetFraction else 0f
        val step = 13.dp.toPx()
        val middle = at.coerceIn(minOf(3f, (count - 1) / 2f), maxOf((count - 1) / 2f, count - 4f))
        val sign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        val y = size.height * .65f
        for (index in maxOf(0, middle.toInt() - 3)..minOf(count - 1, middle.toInt() + 4)) {
            val proximity = (4f - abs(middle - index)).coerceIn(0f, 1f)
            drawCircle(
                rest,
                2.5.dp.toPx() * proximity,
                Offset(center.x + sign * (index - middle) * step, y),
            )
        }
        val x = center.x + sign * (at - middle) * step
        val half =
            2.5.dp.toPx() + if (motion) abs(pager.currentPageOffsetFraction) * step * .5f else 0f
        drawLine(
            active,
            Offset(x - half, y),
            Offset(x + half, y),
            5.dp.toPx(),
            androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

@Composable
internal fun Spotlight(
    book: Book,
    rotate: Boolean,
    offline: Boolean,
    modifier: Modifier = Modifier,
    next: () -> Unit,
) {
    val r = reader
    val white = Color(0xFFFAFFF8)
    val playing = r.playingId == book.itemId
    val style = glass
    val animated = style.animate && !style.options.reduceTransparency && !r.prefs.nightPlayer
    var swatch by remember(r.id, book.itemId, book.cover) { mutableStateOf(Color(0xFF134843)) }
    val background =
        animateColorAsState(
            swatch,
            if (animated) tween(460) else snap(),
            label = "封面配色",
        )
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (style.enabled) 26.dp else 24.dp))
            .drawBehind {
                val ink = background.value
                val edge = lerp(ink, Color.Black, if (style.dark) .38f else .14f)
                val glow = lerp(ink, Color.White, if (style.dark) .07f else .16f)
                drawRect(Brush.linearGradient(listOf(edge, ink, glow)))
            }
            .then(
                if (style.clear) Modifier.liquid(GlassKind.Panel, 26.dp, tint = Color.Transparent)
                else Modifier
            )
            .combinedClickable(
                onClick = { r.book(book.itemId) },
                onLongClickLabel = "更多书籍操作",
                onLongClick = { r.shortcuts = BookShortcuts(book) },
            )
    ) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width * .79f, size.height * .69f)
            repeat(7) { i ->
                drawCircle(
                    Color.White.copy(alpha = .085f),
                    size.height * (.32f + .115f * i),
                    center,
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
        val compact =
            maxWidth < 330.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.18f
        val tiny =
            maxWidth < 305.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.35f
        val size = (maxWidth * if (compact) .29f else .34f).coerceIn(76.dp, 174.dp)
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 19.dp, end = 21.dp, top = 17.dp, bottom = 19.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReaderIcon(
                        R.drawable.ic_auto_awesome,
                        null,
                        Modifier.size(17.dp),
                        tint = Color(0xFFFED59B),
                    )
                    Text(
                        "随心听",
                        fontSize = 14.sp,
                        color = Color(0xFFFED59B),
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    book.title,
                    color = white,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 30.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                val byline =
                    listOfNotNull(
                            book.authorLine.takeIf(String::isNotEmpty),
                            book.durationMs?.let(::clock),
                        )
                        .joinToString(" · ")
                Hint(
                    byline.ifBlank { book.narratorLine },
                    color = white.copy(alpha = .8f),
                    maxLines = 1,
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        {
                            if (playing) r.controls.toggle()
                            else r.play(book.itemId, offline = true.takeIf { offline })
                        },
                        colors =
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = white,
                                contentColor = Color(0xFF144E41),
                            ),
                        contentPadding =
                            PaddingValues(
                                horizontal = if (compact) 9.dp else 13.dp,
                                vertical = 9.dp,
                            ),
                    ) {
                        if (!tiny)
                            ReaderIcon(
                                if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                                null,
                                Modifier.size(19.dp),
                            )
                        Text(
                            if (playing) "暂停" else "开听",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    if (rotate && compact)
                        IconButton(next) {
                            ReaderIcon(R.drawable.ic_shuffle, "换一本", tint = white)
                        }
                    else if (rotate)
                        TextButton(
                            next,
                            Modifier.padding(start = 4.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) {
                            ReaderIcon(
                                R.drawable.ic_shuffle,
                                null,
                                Modifier.size(16.dp),
                                tint = white,
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("换一本", fontSize = 13.sp, color = white, maxLines = 1)
                        }
                }
            }
            Box(Modifier.size(size).rotate(6f).shadow(10.dp, RoundedCornerShape(13.dp))) {
                BookArt(book, Modifier.fillMaxSize(), onInk = { swatch = it })
            }
        }
    }
}

@Composable
fun DiscoveryIndex(kind: String) {
    val r = reader
    val library = r.prefs.libraryId
    val showBooks = kind == "catalog" || kind == "unheard"
    val title =
        when (kind) {
            "catalog" -> "全部书目"
            "unheard" -> "还没听过"
            else -> SearchScope.entries.find { it.entityKind == kind }?.label ?: "发现"
        }
    Column(Modifier.fillMaxSize()) {
        Header(title) { if (showBooks) ViewMode() }
        if (showBooks) {
            val data =
                pages(
                    "browse-works",
                    library,
                    kind,
                    refresh = r.listeningSignal,
                    identity = Book::itemId,
                ) {
                    r.api.books(
                        library = library,
                        availability = "available",
                        audio = true,
                        listening = "not_started".takeIf { kind == "unheard" },
                        cursor = it,
                    )
                }
            BookResults(data, empty = "当前书库暂无可听作品")
        } else {
            val data =
                pages("browse-entities", library, kind, identity = EntityRow::entityId) { cursor ->
                    r.api.entities(kind, library = library, cursor = cursor)
                }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = indent, vertical = 8.dp),
            ) {
                items(data.items, key = { it.entityId }) { EntityLine(kind, it) }
                item { data.Tail("还没有${title}信息", "书籍资料补全后会出现在这里。") }
            }
        }
    }
}
