@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun HomeScreen() {
    val r = reader
    val library = r.prefs.libraryId
    val feed = r.session.feed
    val network by r.connection.network.collectAsStateWithLifecycle()
    val home = feed.home
    val recent = feed.recent
    val listening = r.listeningSignal
    val overviewSignal = r.changes.homeSignal
    LaunchedEffect(feed, network, overviewSignal, home.nonce) {
        feed.loadHome(network, overviewSignal)
    }
    LaunchedEffect(feed) {
        if (recent.value != null) feed.loadRecent(network, listening, r.changes.recent)
    }
    RefreshInbox()
    val inbox = feed.inbox.data
    val messages = r.site.siteMessages
    val inboxSignal = listOf(network, messages, r.changes.notices, r.foregroundGeneration)
    LaunchedEffect(feed, inboxSignal, inbox.nonce) {
        if (network != null)
            feed.inbox.read(inboxSignal) { r.api.notifications(true.takeIf { messages }) }
    }
    val problems by remember(r) { r.vm.dao.problems(r.id) }.collectAsStateWithLifecycle(emptyList())
    val pending = problems.count { it.conflict != null }
    val playing by
        remember(r) {
                r.controls.state
                    .map { it.book?.takeIf { book -> it.owner == r.id && !it.finished } }
                    .distinctUntilChanged()
            }
            .collectAsStateWithLifecycle(null)
    val beside = LocalBesideItem.current
    val candidates =
        remember(r.resumeCandidates, playing, beside) {
            (listOfNotNull(playing) + r.resumeCandidates)
                .distinctBy { it.itemId }
                .filterNot { it.itemId == beside }
        }
    val lead = candidates.firstOrNull()
    val data = home.value
    val highlight = data?.recentlyAdded?.firstOrNull { it.itemId != beside && it.canListen }
    val offline = network == null || (home.error != null && recent.error != null && data == null)
    val preview = if (!offline && data == null) feed.preview else null
    val counts = data?.counts ?: preview?.counts
    val pager =
        if (glass.clear && !offline && candidates.size > 1)
            // A replaced feed must not expose a new page count to the old page provider.
            key(library, candidates.map { it.itemId }) { rememberPagerState { candidates.size } }
        else null
    // Wait for a completed swipe before changing the rows below the card.
    // The dock, permission probe and playback still follow the real lead.
    val featuredId =
        candidates.getOrNull(pager?.settledPage ?: 0)?.itemId ?: lead?.itemId ?: highlight?.itemId
    val added =
        remember(data, preview, featuredId, beside) {
            (data?.recentlyAdded ?: preview?.recentlyAdded).orEmpty().filter {
                it.itemId != featuredId && it.itemId != beside
            }
        }
    val suggested =
        if (offline) r.availableInLibrary.firstOrNull()?.book()
        else data?.recentlyAdded?.firstOrNull { it.canListen }
    // The home cards contain no permission flags. Check just the visible lead,
    // never infer privileges from quotas or enumerate the user's libraries.
    val probe = lead ?: highlight?.takeUnless { recent.busy && recent.value == null }
    val access =
        listOf(
            probe?.itemId,
            probe?.mediaVersionId,
            network,
            r.connection.downloadAccess.epoch,
            home.nonce,
        )
    LaunchedEffect(feed, access, r.site.downloadChannelOpen) {
        if (probe != null && network != null && r.site.downloadChannelOpen)
            feed.permission.read(access) { r.connection.detail(probe.itemId) }
    }
    LaunchedEffect(suggested, library) {
        if (r.nav.currentDestination?.route == "home") r.suggestedTitle = suggested
    }
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(home.busy, recent.busy) {
        if (!home.busy && !recent.busy) pulling = false
    }
    val waitingHome = home.busy && data == null
    val waitingRecent = recent.busy && recent.value == null
    val waitingOverview = !offline && waitingHome && counts == null
    fun refresh() {
        if (r.connection.localPaused) {
            pulling = false
            r.requestLocalConsent = true
            return
        }
        home.reload()
        recent.reload()
        inbox.reload()
        r.refreshAnnouncement()
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = indent, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val unread = inbox.value?.unread ?: 0
            BoxWithConstraints(Modifier.weight(1f)) {
                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                Logo(word = maxWidth >= 49.dp + (94 * scale).dp)
            }
            if (r.mayDownload) {
                HomeIconButton(R.drawable.ic_download, "离线下载") { r.go("downloads") }
                Spacer(Modifier.width(8.dp))
            }
            MessageBell(unread)
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(
                { r.go("find") },
                Modifier.liquid(reactive = true),
                colors =
                    if (glass.enabled)
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = androidx.compose.ui.graphics.Color.Transparent,
                            contentColor = colors.primary,
                        )
                    else ButtonDefaults.filledTonalButtonColors(),
                contentPadding = PaddingValues(horizontal = 13.dp),
            ) {
                ReaderIcon(R.drawable.ic_search, null, Modifier.size(19.dp))
                Spacer(Modifier.width(4.dp))
                Text("找书")
            }
            Spacer(Modifier.width(9.dp))
        }
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                refresh()
            },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = sectionList("home"),
                contentPadding =
                    PaddingValues(
                        start = indent,
                        end = indent,
                        top = 6.dp,
                        bottom = 28.dp + LocalDockInset.current,
                    ),
            ) {
                if (offline)
                    item {
                        Paper(Modifier.padding(bottom = 12.dp), colors.tertiaryContainer) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (r.connection.localPaused) "局域网 HTTP 已暂停"
                                        else "暂时无法连接书库",
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onTertiaryContainer,
                                    )
                                    Hint(
                                        if (r.connection.localPaused) "请在可信网络上重新确认连接"
                                        else if (r.availableInLibrary.isEmpty()) "请检查网络和服务器状态"
                                        else "已下载的书仍可离线收听",
                                        color = colors.onTertiaryContainer,
                                    )
                                }
                                if (r.downloads.isNotEmpty())
                                    TextButton({ r.go("downloads") }) { Text("下载") }
                                if (r.connection.localPaused)
                                    TextButton({ refresh() }) { Text("确认连接") }
                                else
                                    Action(
                                        R.drawable.ic_refresh,
                                        "重新连接",
                                        colors.onTertiaryContainer,
                                    ) {
                                        refresh()
                                    }
                            }
                        }
                    }
                if (pending > 0)
                    item {
                        RowItem(
                            R.drawable.ic_sync_problem,
                            "有 $pending 处进度冲突",
                            "选择本机或服务器位置后继续同步",
                        ) {
                            r.go("sync")
                        }
                    }
                if (
                    lead != null &&
                        (!offline || r.local(lead.itemId)?.valid() == true || playing != null)
                ) {
                    item {
                        if (pager != null) ContinueCarousel(candidates, pager)
                        else ContinueCard(lead)
                    }
                } else if (!offline && data == null && (waitingHome || waitingRecent)) {
                    item {
                        Banner { width ->
                            Box(
                                Modifier.fillMaxWidth().height(if (glass.clear) 150.dp else width),
                                contentAlignment = Alignment.Center,
                            ) {
                                Pending("正在读取书库")
                            }
                        }
                    }
                } else if (highlight != null) {
                    item { NewBookCard(highlight) }
                }
                if (!offline || r.downloads.isNotEmpty()) item { HomeActions() }
                if (r.prefs.dailyGoalMinutes > 0)
                    item {
                        Spacer(Modifier.height(9.dp))
                        DailySummary()
                    }
                val available =
                    if (!offline) emptyList()
                    else r.availableInLibrary.filter { it.bookId != lead?.itemId }
                if (available.isNotEmpty()) {
                    item { Section("可离线收听", "全部下载") { r.go("downloads") } }
                    items(available.take(5)) { row ->
                        val title = remember(row.bookData) { row.book() }
                        BookRow(
                            title,
                            "已下载 · ${sizeText(row.bytes)}",
                            play = { r.play(title, offline = true) },
                        )
                    }
                }
                if (candidates.size > 1 && !offline) {
                    item {
                        Spacer(Modifier.height(13.dp))
                        Section("最近收听", "全部在听") {
                            r.shelfPage = 0
                            r.tab("shelf")
                        }
                    }
                    items(candidates.filterNot { it.itemId == featuredId }.take(3)) { book ->
                        BookRow(book, play = { r.play(book) })
                    }
                }
                if (counts != null || waitingOverview) {
                    if (added.isNotEmpty() || waitingOverview)
                        item(key = "recently-added") {
                            Spacer(Modifier.height(12.dp))
                            Section("最近入库", "更多书目") { r.go("find") }
                            // A keyed LazyRow otherwise anchors to the old leading book
                            // and hides new arrivals to its left when the preview is replaced.
                            key(added.firstOrNull()?.itemId) { BookStrip(added, waitingOverview) }
                        }
                    if (data != null && data.continueSeries.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(11.dp))
                            Section("系列下一卷")
                        }
                        items(data.continueSeries.take(5)) { book ->
                            BookRow(
                                book,
                                listOfNotNull(book.seriesName, book.seriesVolume?.let { "第 $it 卷" })
                                    .joinToString(" · "),
                                play = { r.play(book) },
                            )
                        }
                    }
                    if (data != null && data.recentlyAdded.isEmpty() && lead == null)
                        item {
                            StatusPanel(
                                if (data.counts.readableItems == 0) "当前书库暂无书籍" else "暂时没有可续听的书",
                                if (r.libraryScope.canSwitch) "可以切换书库，或前往「找书」浏览已有书目。" else null,
                                R.drawable.ic_auto_stories,
                                "浏览书库",
                            ) {
                                r.go("find")
                            }
                        }
                    item(key = "library-counts") {
                        Spacer(Modifier.height(18.dp))
                        Paper(color = colors.surfaceContainerLow) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround,
                            ) {
                                listOf(
                                        "馆藏" to counts?.readableItems,
                                        "在听" to counts?.inProgressItems,
                                        "已听完" to counts?.completedItems,
                                    )
                                    .forEachIndexed { index, (label, value) ->
                                        Column(
                                            Modifier.weight(1f).clickable {
                                                when (index) {
                                                    0 -> r.go("find")
                                                    1 -> {
                                                        r.shelfPage = 0
                                                        r.tab("shelf")
                                                    }
                                                    else -> r.go(HistoryTab.Completed.route)
                                                }
                                            },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text(
                                                value?.toString() ?: "—",
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Hint(label)
                                        }
                                    }
                            }
                        }
                    }
                }
                if (home.error != null && data == null && !offline && !home.busy)
                    item {
                        StatusPanel(
                            "读取书库失败",
                            home.error,
                            R.drawable.ic_cloud_off,
                            "重试",
                            home::reload,
                        )
                    }
            }
        }
    }
}

@Composable
private fun Banner(book: Book? = null, content: @Composable RowScope.(Dp) -> Unit) {
    if (book != null && glass.clear) {
        ListeningBanner(book, content)
        return
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .then(
                if (glass.enabled) Modifier.liquid(GlassKind.Banner, 26.dp)
                else
                    Modifier.clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(colors.primaryContainer, colors.secondaryContainer)
                            )
                        )
            )
            .padding(17.dp)
    ) {
        val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.18f
        val width = minOf(maxWidth * if (largeText) .32f else .39f, 164.dp)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content(width)
        }
    }
}

@Composable
private fun FeaturedJacket(book: Book, width: Dp) {
    val r = reader
    val anchor = rememberJacketAnchor(book)
    val size = if (glass.clear) Modifier.size(width, width * 1.25f) else Modifier.size(width)
    BookArt(
        book,
        size.clickable(onClickLabel = "查看专辑") {
            anchor?.open()
            r.book(book.itemId)
        },
        large = true,
        fitJacket = true,
        anchor = anchor,
    )
}

@Composable
internal fun ContinueCard(book: Book, titleLines: Int = 1) {
    val r = reader
    val state by r.controls.state.collectAsStateWithLifecycle()
    val same = state.owner == r.id && state.itemId == book.itemId && !state.finished
    val ms = if (same) state.positionMs else book.card?.progressMs ?: 0L
    val layout = if (same) state.timeline else null
    val duration = layout?.durationMs ?: book.durationMs
    val small = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.18f
    val percent = if (duration == null) "" else "  ·  ${listeningPercent(ms, duration)}"
    val chapter = layout?.chapter(ms)
    val live = same && state.playRequested
    val text =
        if (chapter == null || chapter.title.isBlank() || chapter.title == book.title)
            "听至 ${clock(ms)}$percent"
        else "${chapter.title}  ·  ${clock(ms - chapter.startMs)}"
    Banner(book) { width ->
        FeaturedJacket(book, width)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val light = LocalSoundLight.current
                if (same && light != null && light.item == book.itemId)
                    SoundBars(light, colors.primary)
                else
                    ReaderIcon(
                        R.drawable.ic_graphic_eq,
                        null,
                        tint = colors.primary,
                        modifier = Modifier.size(17.dp),
                    )
                Spacer(Modifier.width(5.dp))
                Text(
                    if (same && state.playing) "正在收听" else "上次听到",
                    color = colors.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                book.title,
                Modifier.clickable { if (same) r.go("player") else r.book(book.itemId) },
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Bold,
                minLines = titleLines,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (glass.clear) colors.onSurface else colors.onPrimaryContainer,
            )
            if (
                glass.clear &&
                    chapter != null &&
                    chapter.title.isNotBlank() &&
                    chapter.title != book.title
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint(chapter.title, Modifier.weight(1f, fill = false), maxLines = 1)
                    Hint(" · ${clock(ms - chapter.startMs)}", maxLines = 1)
                }
            } else Hint(text, maxLines = if (glass.clear && !small) 1 else 2)
            if (duration != null) ProgressLine(ms, duration, Modifier.padding(vertical = 3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReaderButton(
                    onClick = {
                        if (same) {
                            if (!state.playRequested) r.controls.resume(book.itemId)
                            r.go("player")
                        } else r.play(book)
                    },
                    Modifier.weight(1f, fill = false),
                    contentPadding =
                        PaddingValues(horizontal = if (live) 8.dp else 13.dp, vertical = 10.dp),
                ) {
                    if (!live || !small) {
                        ReaderIcon(
                            if (live) R.drawable.ic_headphones_filled else R.drawable.ic_play_arrow,
                            null,
                            Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        when {
                            live -> "播放器"
                            small -> "续听"
                            else -> "继续收听"
                        },
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                }
                if (live) Action(R.drawable.ic_pause, "暂停", colors.primary) { r.controls.toggle() }
            }
        }
    }
}

@Composable
internal fun NewBookCard(book: Book) {
    val r = reader
    Banner(book) { width ->
        FeaturedJacket(book, width)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "新书上架",
                color = colors.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                book.title,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (glass.clear) colors.onSurface else colors.onPrimaryContainer,
            )
            Hint(book.subtitle(), maxLines = 2)
            ReaderButton(
                { r.book(book.itemId) },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text("查看详情")
                ReaderIcon(R.drawable.ic_chevron_right, null, Modifier.size(18.dp))
            }
        }
    }
}
