@file:OptIn(
    ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.audnext.reader.feature

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import java.util.Locale
import kotlinx.coroutines.*

/**
 * The picker can outlive the current track. Apply its result only to the version it was opened for.
 */
internal class CaptionSession : ViewModel() {
    var source by mutableStateOf<CaptionSource?>(null)
    var active by mutableStateOf<TimedText?>(null)
    var pending by mutableStateOf<TimedText?>(null)
    var problem by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var picking: CaptionSource? = null
    private var job: Job? = null

    private fun apply(block: suspend () -> Unit) {
        job?.cancel()
        busy = true
        problem = null
        job = viewModelScope.launch {
            attempt { block() }
                .onFailure {
                    problem =
                        when (it) {
                            is SecurityException -> "无法读取所选字幕，请重新选择"
                            is java.io.IOException -> "读写字幕失败，请检查文件和存储空间"
                            else -> it.explain()
                        }
                }
            busy = false
        }
    }

    fun open(store: CaptionStore, target: CaptionSource, layout: Timeline) {
        if (source == target) return
        source = target
        pending = null
        active = null
        apply {
            val (origin, duration) = target.bounds(layout)
            active = store.load(target)?.copy(originMs = origin, limitMs = origin + duration)
        }
    }

    fun inspect(store: CaptionStore, file: Uri, timeline: Timeline, key: CaptionSource) {
        val selected = picking
        picking = null
        if (source != key || selected != key) {
            problem = "播放内容已经切换，请为当前音频重新选择字幕"
            return
        }
        apply { pending = store.read(file, timeline, key) }
    }

    fun save(store: CaptionStore, file: TimedText) {
        val target = source ?: return
        apply {
            require(file.allowsShift(file.shift)) { "校时后所有字幕都超出了音频范围" }
            store.save(target, file)
            active = file
            pending = null
        }
    }

    fun remove(store: CaptionStore) {
        val target = source ?: return
        apply {
            store.remove(target)
            active = null
        }
    }
}

@Composable
internal fun CaptionScreen() {
    val r = reader
    val state = r.controls.state.collectAsStateWithLifecycle().value
    val book = state.book
    val layout = state.timeline
    if (book == null || layout == null || state.owner != r.id) {
        Column {
            Header("字幕跟读")
            if (state.preparing != null) Pending(state.preparing)
            else StatusPanel("请先开始收听", action = "返回") { r.back() }
        }
        return
    }
    val session = viewModel<CaptionSession>()
    val store = r.vm.captions
    val mode = r.prefs.captionScopes[book.itemId]?.takeIf { it.version == layout.mediaVersionId }
    var single by
        rememberSaveable(book.itemId, layout.mediaVersionId) {
            mutableStateOf(layout.tracks.size > 1 && mode?.separate == true)
        }
    val trackNumber = layout.trackIndex(state.positionMs) + 1
    val track = layout.tracks[trackNumber - 1]
    val key =
        remember(r.id, book.itemId, layout.mediaVersionId, single, track.trackId) {
            CaptionSource(r.id, book.itemId, layout.mediaVersionId, track.trackId.takeIf { single })
        }
    val visible = session.active.takeIf { session.source == key }
    val proposed = session.pending.takeIf { session.source == key }
    var dialog by remember(key) { mutableStateOf("") }
    var searching by
        rememberSaveable(key.owner, key.item, key.version, key.track) { mutableStateOf(false) }
    var query by
        rememberSaveable(key.owner, key.item, key.version, key.track) { mutableStateOf("") }
    var following by remember(key) { mutableStateOf(true) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) session.inspect(store, uri, layout, key) else session.picking = null
        }
    fun select() {
        if (session.busy) return
        session.picking = key
        runCatching { picker.launch(arrayOf("*/*")) }.onFailure { session.problem = "没有可用的文件选择器" }
    }
    LaunchedEffect(key) { session.open(store, key, layout) }
    LaunchedEffect(key, visible != null) {
        if (visible != null && mode?.separate != single) {
            attempt { store.rememberScope(key) }.onFailure { r.notice("未能保存字幕偏好，可继续跟读") }
        }
        if (visible == null && !session.busy) {
            searching = false
            query = ""
        }
    }
    fun endSearch() {
        query = ""
        searching = false
        following = true
    }
    BackHandler(enabled = searching || proposed != null) {
        if (proposed != null) session.pending = null else endSearch()
    }
    if (r.prefs.captionAwake && visible != null && state.playing && proposed == null) {
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view) {
            val before = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = before }
        }
    }
    val current = visible?.lineAt(state.positionMs) ?: -1
    fun go(index: Int, play: Boolean) {
        if (visible == null || index !in visible.cues.indices) return
        r.controls.seek(visible.startAt(index, layout.durationMs), play)
        endSearch()
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Header(book.title) {
            if (visible != null && proposed == null) {
                Action(
                    if (searching) Icons.Outlined.Close else Icons.Outlined.Search,
                    if (searching) "结束搜索" else "搜索字幕",
                ) {
                    if (searching) endSearch() else searching = true
                }
                Action(Icons.Outlined.Tune, "调整字幕") { dialog = "tune" }
            }
            if (proposed == null) Action(Icons.Outlined.MoreVert, "字幕选项") { dialog = "options" }
        }
        if (searching && visible != null && proposed == null)
            Box(Modifier.padding(horizontal = indent, vertical = 5.dp)) {
                val focus = remember { FocusRequester() }
                SearchBox(query, "查找句子", request = focus) { query = it.take(100) }
                LaunchedEffect(focus) { focus.requestFocus() }
            }
        else
            Row(
                Modifier.fillMaxWidth().padding(horizontal = indent).heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val label =
                    if (state.chapterTitle == book.title)
                        clock(state.positionMs) + " / " + clock(layout.durationMs)
                    else state.chapterTitle
                Hint(label, Modifier.weight(1f), maxLines = 1)
                TextButton(
                    { dialog = "options" },
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text(if (single) "第 $trackNumber 轨" else "整书字幕")
                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(17.dp))
                }
            }
        session.problem?.let {
            Hint(it, Modifier.padding(horizontal = indent), color = colors.error)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                session.busy -> Box(Modifier.align(Alignment.Center)) { Pending("正在处理字幕") }
                proposed != null ->
                    Column(
                        Modifier.widthIn(max = 660.dp)
                            .align(Alignment.TopCenter)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = indent, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Paper(color = colors.primaryContainer) {
                            Text(
                                proposed.filename,
                                fontWeight = FontWeight.Bold,
                                color = colors.onPrimaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Hint(
                                "${proposed.cues.size} 条 · ${if (single) "从当前音轨起点计时" else "从全书起点计时"}",
                                color = colors.onPrimaryContainer,
                            )
                        }
                        proposed.cues.take(3).forEach { line ->
                            Hint(clock(line.startMs), color = colors.primary)
                            Text(line.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        if (visible != null) Hint("将替换字幕副本，保留原文件。", color = colors.tertiary)
                        ReaderButton(
                            {
                                session.save(store, proposed)
                                following = true
                                query = ""
                                searching = false
                            },
                            Modifier.fillMaxWidth(),
                        ) {
                            Text("使用这份字幕")
                        }
                        TextButton({ session.pending = null }, Modifier.fillMaxWidth()) {
                            Text("取消")
                        }
                    }
                visible == null ->
                    Column(
                        Modifier.align(Alignment.Center)
                            .widthIn(max = 530.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = indent, vertical = 15.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Outlined.Subtitles,
                            null,
                            Modifier.size(70.dp)
                                .background(colors.secondaryContainer, CircleShape)
                                .padding(17.dp),
                            tint = colors.primary,
                        )
                        Spacer(Modifier.height(15.dp))
                        Text("边听边读", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Hint("支持 SRT、VTT 和 LRC，文件不超过 4 MB。", Modifier.padding(vertical = 12.dp))
                        if (layout.tracks.size > 1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Chip("整本书", !single) { single = false }
                                Chip("当前音轨", single) { single = true }
                            }
                            Hint(
                                if (single) "从第 $trackNumber 轨开头计时。" else "从全书起点计时。",
                                Modifier.padding(top = 7.dp),
                            )
                        }
                        ReaderButton(
                            { select() },
                            Modifier.padding(vertical = 13.dp).heightIn(min = 48.dp),
                        ) {
                            Text("选择本机字幕")
                        }
                        Hint("字幕副本只保存在这台设备，不上传到站点。")
                    }
                else -> {
                    androidx.compose.runtime.key(key) {
                        CaptionLines(
                            visible,
                            state,
                            book,
                            query.trim(),
                            current,
                            following,
                            { following = it },
                            { go(it, true) },
                        ) {
                            session.save(store, visible.copy(shift = it))
                        }
                    }
                    if (!following && query.isBlank())
                        FilledTonalButton(
                            { following = true },
                            Modifier.align(Alignment.BottomCenter).padding(8.dp),
                        ) {
                            Icon(Icons.Outlined.MyLocation, null, Modifier.size(17.dp))
                            Text(" 回到当前句")
                        }
                }
            }
        }
        if (!androidx.compose.foundation.layout.WindowInsets.isImeVisible) {
            if (state.loop != null)
                TextButton(r.controls::clearLoop, Modifier.align(Alignment.CenterHorizontally)) {
                    Text("正在复听第 ${state.loop.pass} 遍 · 结束复听")
                }
            state.error?.let {
                Hint(it, Modifier.padding(horizontal = indent), color = colors.error)
            }
            ProgressLine(state.positionMs, layout.durationMs, Modifier.padding(horizontal = indent))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Action(Icons.Outlined.BookmarkAdd, "在当前位置加书签") { r.addMark(book, state.positionMs) }
                Action(Icons.Rounded.SkipPrevious, "上一句", enabled = current > 0) {
                    go(current - 1, false)
                }
                FilledIconButton(r.controls::toggle, Modifier.size(56.dp)) {
                    Icon(
                        if (state.playRequested) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (state.playRequested) "暂停" else "播放",
                        Modifier.size(30.dp),
                    )
                }
                Action(
                    Icons.Rounded.SkipNext,
                    "下一句",
                    enabled = visible != null && current < visible.cues.lastIndex,
                ) {
                    go(current + 1, false)
                }
                TextButton({ r.sheet = "speed" }, contentPadding = PaddingValues(3.dp)) {
                    Text(speedText(state.speed))
                }
            }
        }
    }
    when (dialog) {
        "options" ->
            Sheet("字幕选项", { dialog = "" }) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (visible != null) Hint("${visible.filename} · ${visible.cues.size} 条")
                    if (layout.tracks.size > 1) {
                        RowItem(
                            if (!single) Icons.Rounded.CheckCircle
                            else Icons.Outlined.RadioButtonUnchecked,
                            "整书时间轴",
                        ) {
                            single = false
                            dialog = ""
                        }
                        RowItem(
                            if (single) Icons.Rounded.CheckCircle
                            else Icons.Outlined.RadioButtonUnchecked,
                            "按音轨分开",
                            "每条音轨可以配不同字幕",
                        ) {
                            single = true
                            dialog = ""
                        }
                    }
                    RowItem(Icons.Outlined.FileOpen, if (visible == null) "选择字幕" else "更换字幕") {
                        dialog = ""
                        select()
                    }
                    if (visible != null) {
                        RowItem(Icons.Outlined.Tune, "时间校准与字号") { dialog = "tune" }
                        RowItem(Icons.Outlined.DeleteOutline, "移除当前字幕副本", colored = true) {
                            dialog = "remove"
                        }
                    }
                    CaptionAwakeSwitch()
                    NightPlayerSwitch()
                }
            }
        "remove" ->
            Confirm("移除字幕", "保留原文件与音频。", "移除", { dialog = "" }) {
                session.remove(store)
            }
        "tune" ->
            if (visible != null)
                TuneCaptions(visible, { dialog = "" }) { shift ->
                    session.save(store, visible.copy(shift = shift))
                    following = true
                }
    }
}

@Composable
private fun CaptionLines(
    transcript: TimedText,
    state: PlayState,
    book: Book,
    query: String,
    current: Int,
    following: Boolean,
    follow: (Boolean) -> Unit,
    seek: (Int) -> Unit,
    align: (Long) -> Unit,
) {
    val r = reader
    val cues = transcript.cues
    val layout = book.timeline ?: return
    val duration = layout.durationMs
    // Leave the original list in place for normal following. Only allocate hit indexes for a
    // search.
    val matches = remember(cues, query) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(matches) {
        if (query.isEmpty()) return@LaunchedEffect
        if (cues.size > 1_000) delay(150L)
        matches.value =
            withContext(Dispatchers.Default) {
                cues.indices.filter { position ->
                    if (position % 256 == 0) ensureActive()
                    cues[position].text.contains(query, ignoreCase = true)
                }
            }
    }
    val rows = matches.value
    val lines = rememberLazyListState()
    val dragging by lines.interactionSource.collectIsDraggedAsState()
    var context by remember(transcript) { mutableStateOf<Pair<Int, Long>?>(null) }
    LaunchedEffect(dragging) { if (dragging) follow(false) }
    LaunchedEffect(rows) { if (rows != null && rows.isNotEmpty()) lines.scrollToItem(0) }
    LaunchedEffect(following, current, query) {
        if (following && current in cues.indices && query.isBlank() && !dragging) {
            withFrameNanos {}
            val height = lines.layoutInfo.viewportSize.height
            if (kotlin.math.abs(lines.firstVisibleItemIndex - current) > 5)
                lines.scrollToItem(current, -height / 3)
            else lines.animateScrollToItem(current, -height / 3)
        }
    }
    val size = r.prefs.captionSize.coerceIn(14, 34)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (query.isNotEmpty() && rows == null) Pending("正在查找字幕")
        else if (rows != null && rows.isEmpty())
            StatusPanel("没有匹配的字幕", icon = Icons.Outlined.SearchOff)
        else {
            if (rows != null)
                Hint(
                    "找到 ${rows.size} 句 · 点句子开始收听",
                    Modifier.fillMaxWidth()
                        .widthIn(max = 740.dp)
                        .padding(horizontal = indent, vertical = 6.dp),
                )
            LazyColumn(
                Modifier.widthIn(max = 740.dp).fillMaxSize(),
                state = lines,
                contentPadding = PaddingValues(horizontal = indent, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rows?.size ?: cues.size, key = { rows?.get(it) ?: it }) { offset ->
                    val index = rows?.get(offset) ?: offset
                    val line = cues[index]
                    val active =
                        index == current && state.positionMs < transcript.stopAt(index, duration)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(17.dp))
                            .background(
                                if (active) colors.primaryContainer
                                else androidx.compose.ui.graphics.Color.Transparent
                            )
                            .combinedClickable(
                                onClickLabel = "跳到这句话",
                                onClick = { seek(index) },
                                onLongClickLabel = "句子操作",
                                onLongClick = { context = index to state.positionMs },
                            )
                            .padding(horizontal = 13.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                    ) {
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Hint(
                                clock(transcript.startAt(index, duration)),
                                color = if (active) colors.onPrimaryContainer else muted,
                            )
                            Text(
                                emphasizeMatch(line.text, query),
                                color =
                                    if (active) colors.onPrimaryContainer
                                    else colors.onSurface.copy(alpha = .78f),
                                fontSize = size.sp,
                                lineHeight = (size * 1.55f).sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                        if (active)
                            Icon(
                                Icons.Rounded.GraphicEq,
                                "当前句",
                                Modifier.size(19.dp),
                                tint = colors.primary,
                            )
                    }
                }
                item { Spacer(Modifier.height(75.dp)) }
            }
        }
    }
    context?.let { (index, at) ->
        val cue = cues.getOrNull(index) ?: return@let
        val start = transcript.startAt(index, duration)
        val end = transcript.stopAt(index, duration)
        Sheet("句子操作", { context = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    cue.text,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                RowItem(Icons.Rounded.PlayArrow, "从这句听", value = clock(start)) {
                    context = null
                    seek(index)
                }
                if (end - start >= 2000)
                    RowItem(Icons.Outlined.Repeat, "复听这句 3 遍", "复听后从句末继续收听") {
                        context = null
                        follow(true)
                        r.controls.loop(book.itemId, start, end, 3)
                    }
                RowItem(Icons.Outlined.BookmarkAdd, "在句首加书签", "只记录位置和章节名") {
                    context = null
                    r.addMark(book, start)
                }
                RowItem(Icons.Outlined.EditNote, "在这里写笔记") {
                    context = null
                    r.vm.noteDraft = NoteDraft(r.id, book, start)
                }
                RowItem(Icons.Outlined.Sync, "把这句对齐到 ${clock(at)}", "平移这份字幕的所有时间点") {
                    context = null
                    align(at - cue.startMs)
                    follow(true)
                }
            }
        }
    }
}

@Composable
private fun TuneCaptions(text: TimedText, close: () -> Unit, change: (Long) -> Unit) {
    val r = reader
    var delay by rememberSaveable(text.shift) { mutableLongStateOf(text.shift) }
    var size by rememberSaveable { mutableIntStateOf(r.prefs.captionSize) }
    Sheet("时间校准与字号", close) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Section("字幕时间", "归零") { delay = 0 }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FilledTonalButton({ delay -= 500L }, contentPadding = PaddingValues(11.dp)) {
                    Text("提前 0.5 秒")
                }
                Text(
                    String.format(Locale.ROOT, "%+.2f s", delay / 1000.0),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold,
                )
                FilledTonalButton({ delay += 500L }, contentPadding = PaddingValues(11.dp)) {
                    Text("延后 0.5 秒")
                }
            }
            Hint("长按字幕可对齐到当前位置。")
            Section("字幕字号  $size")
            Slider(size.toFloat(), { size = it.toInt() }, valueRange = 14f..34f, steps = 19)
            Text(
                "听到哪一句，就读到哪一句。",
                fontSize = size.sp,
                lineHeight = (size * 1.55f).sp,
                color = colors.primary,
            )
            val valid = text.allowsShift(delay)
            if (!valid) Hint("此偏移量会让所有字幕都超出音频范围，请调整或归零。", color = colors.error)
            ReaderButton(
                {
                    r.preferences { it.copy(captionSize = size) }
                    if (text.shift != delay) change(delay)
                    close()
                },
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                enabled = valid,
            ) {
                Text("应用")
            }
        }
    }
}

@Composable
internal fun SubtitleStorageRow() {
    val r = reader
    var clear by remember { mutableStateOf(false) }
    val usage = fetch(r.id) { r.vm.captions.usage(r.id) }
    val bytes = usage.value ?: return
    if (bytes > 0)
        RowItem(Icons.Outlined.Subtitles, "清理字幕副本", "仅影响当前账号的本机字幕", sizeText(bytes)) {
            clear = true
        }
    if (clear)
        Confirm("清理全部字幕副本", "移除本机字幕和校准记录，保留原文件。", "清理", { clear = false }) {
            r.vm.launch("已清理字幕副本") {
                r.vm.captions.clear(r.id)
                usage.reload()
            }
        }
}

@Composable
internal fun CaptionAwakeSwitch() {
    val r = reader
    SwitchRow("跟读时保持亮屏", r.prefs.captionAwake) { value ->
        r.preferences { it.copy(captionAwake = value) }
    }
}
