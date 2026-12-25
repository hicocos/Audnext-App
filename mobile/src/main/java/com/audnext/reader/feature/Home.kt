@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun HomeScreen() {
    val r = reader
    val library = r.prefs.libraryId
    val feed = r.session.feed
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val home = feed.home
    val recent = feed.recent
    val listening = r.listeningSignal
    LaunchedEffect(feed, network, listening, home.nonce) {
        feed.loadHome(network, listening)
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
    // Show the first two responses together when they arrive close to each other.
    // A slow endpoint must not hold up the other one or hide data during refresh.
    val waitingHome = home.busy && data == null
    val waitingRecent = recent.busy && recent.value == null
    var revealed by remember(feed) { mutableStateOf(false) }
    val loading = !revealed && !offline && (waitingHome || waitingRecent)
    LaunchedEffect(feed, loading, waitingHome, waitingRecent, lead != null) {
        if (loading) delay(if (waitingHome && waitingRecent && lead == null) 450L else 100L)
        revealed = true
    }
    val site = r.site
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = indent, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val unread = inbox.value?.unread ?: 0
            val limits = androidx.compose.ui.platform.LocalDensity.current
            val screen =
                androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width /
                    limits.density
            val needed = 145 + 140 * limits.fontScale + if (unread > 0) 48 else 0
            Logo(word = screen >= needed)
            Spacer(Modifier.weight(1f))
            if (unread > 0)
                BadgedBox(
                    badge = { Badge { Text(if (unread > 99) "99+" else unread.toString()) } }
                ) {
                    Action(R.drawable.ic_notifications, "$unread 条未读消息") {
                        r.go("notifications")
                    }
                }
            if (r.mayDownload) Action(R.drawable.ic_download, "离线下载") { r.go("downloads") }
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
                home.reload()
                recent.reload()
                inbox.reload()
            },
            modifier = Modifier.weight(1f),
        ) {
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Pending("正在读取书库")
                }
                return@PullToRefreshBox
            }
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
                                        "暂时无法连接书库",
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onTertiaryContainer,
                                    )
                                    Hint(
                                        if (r.availableInLibrary.isEmpty()) "请检查网络和服务器状态"
                                        else "已下载的书仍可离线收听",
                                        color = colors.onTertiaryContainer,
                                    )
                                }
                                if (r.downloads.isNotEmpty())
                                    TextButton({ r.go("downloads") }) { Text("下载") }
                                Action(R.drawable.ic_refresh, "重新连接", colors.onTertiaryContainer) {
                                    home.reload()
                                    recent.reload()
                                    inbox.reload()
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
                    item { ContinueCard(lead) }
                } else if (!offline && data == null && (waitingHome || waitingRecent)) {
                    item {
                        Banner { width ->
                            Box(Modifier.fillMaxWidth().height(width), contentAlignment = Alignment.Center) {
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
                            play = { r.play(row.bookId, offline = true) },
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
                    items(
                        candidates
                            .drop(1)
                            .filter { !offline || r.local(it.itemId)?.valid() == true }
                            .take(3)
                    ) { book ->
                        BookRow(book, play = { r.play(book.itemId) })
                    }
                }
                if (data != null) {
                    val featuredId = lead?.itemId ?: highlight?.itemId
                    val added =
                        data.recentlyAdded.filter { it.itemId != featuredId && it.itemId != beside }
                    if (added.isNotEmpty())
                        item {
                            Spacer(Modifier.height(12.dp))
                            Section("最近入库", "更多书目") { r.go("find") }
                            BookStrip(added)
                        }
                    if (data.continueSeries.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(11.dp))
                            Section("系列下一卷")
                        }
                        items(data.continueSeries.take(5)) { book ->
                            BookRow(
                                book,
                                listOfNotNull(book.seriesName, book.seriesVolume?.let { "第 $it 卷" })
                                    .joinToString(" · "),
                                play = { r.play(book.itemId) },
                            )
                        }
                    }
                    if (data.recentlyAdded.isEmpty() && lead == null)
                        item {
                            StatusPanel(
                                if (data.counts.readableItems == 0) "当前书库暂无书籍" else "暂时没有可续听的书",
                                "可以切换书库，或前往「找书」浏览已有书目。",
                                R.drawable.ic_auto_stories,
                                "浏览书库",
                            ) {
                                r.go("find")
                            }
                        }
                    item {
                        Spacer(Modifier.height(18.dp))
                        Paper(color = colors.surfaceContainerLow) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround,
                            ) {
                                listOf(
                                        "馆藏" to data.counts.readableItems,
                                        "在听" to data.counts.inProgressItems,
                                        "已听完" to data.counts.completedItems,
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
                                                    else -> r.go("history")
                                                }
                                            },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text(
                                                value.toString(),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Hint(label)
                                        }
                                    }
                            }
                        }
                    }
                } else if (home.error != null && !offline)
                    item {
                        StatusPanel(
                            "读取书库失败",
                            home.error,
                            R.drawable.ic_cloud_off,
                            "重试",
                            home::reload,
                        )
                    }
                if (site.announcement.isNotBlank())
                    item {
                        Spacer(Modifier.height(10.dp))
                        Section("站点公告")
                        Text(site.announcement, fontSize = 14.sp, lineHeight = 23.sp, color = muted)
                    }
            }
        }
    }
}

@Composable
private fun Banner(content: @Composable RowScope.(Dp) -> Unit) {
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
internal fun ContinueCard(book: Book) {
    val r = reader
    val state by r.controls.state.collectAsStateWithLifecycle()
    val same = state.owner == r.id && state.itemId == book.itemId && !state.finished
    val ms = if (same) state.positionMs else book.card?.progressMs ?: 0L
    val layout = if (same) state.timeline else null
    val duration = layout?.durationMs ?: book.durationMs
    val small = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.18f
    val percent =
        if (duration == null) "" else "  ·  ${listeningPercent(ms, duration)}"
    val chapter = layout?.chapter(ms)
    val text =
        if (chapter == null || chapter.title.isBlank() || chapter.title == book.title)
            "听至 ${clock(ms)}$percent"
        else "${chapter.title}  ·  ${clock(ms - chapter.startMs)}"
    Banner { width ->
        Box(
            Modifier.width(width).clip(RoundedCornerShape(14.dp)).clickable { r.book(book.itemId) }
        ) {
            BookArt(book, Modifier.fillMaxWidth(), large = true)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = colors.onPrimaryContainer,
            )
            Hint(text, maxLines = 2)
            if (duration != null) ProgressLine(ms, duration, Modifier.padding(vertical = 3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReaderButton(
                    onClick = {
                        if (same) {
                            if (!state.playRequested) r.controls.resume(book.itemId)
                            r.go("player")
                        } else r.play(book.itemId)
                    },
                    Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
                ) {
                    ReaderIcon(
                        if (same && state.playRequested) R.drawable.ic_headphones_filled
                        else R.drawable.ic_play_arrow,
                        null,
                        Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        when {
                            same && state.playRequested -> "播放器"
                            small -> "续听"
                            else -> "继续收听"
                        },
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                }
                if (same && state.playRequested)
                    Action(R.drawable.ic_pause, "暂停", colors.primary) { r.controls.toggle() }
            }
        }
    }
}

@Composable
internal fun NewBookCard(book: Book) {
    val r = reader
    Banner { width ->
        Box(Modifier.width(width).clickable { r.book(book.itemId) }) {
            BookArt(book, Modifier.fillMaxWidth(), large = true)
        }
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
                color = colors.onPrimaryContainer,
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
