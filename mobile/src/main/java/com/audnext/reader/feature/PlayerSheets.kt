@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import kotlin.math.roundToInt
import kotlinx.coroutines.*

@Composable
fun PlayerSheets() {
    val r = reader
    val close = { r.sheet = null }
    if (r.sheet == "effects") {
        SoundEffectsSheet(close)
        return
    }
    val state by r.controls.state.collectAsStateWithLifecycle()
    if (state.owner != r.id) return
    val book = state.book ?: return
    val favorites = state.favorites
    if (favorites != null && r.sheet == "chapters") {
        Sheet(favorites.list?.name ?: "收藏连播", close) { FavoriteDirectory(favorites, close) }
        return
    }
    when (r.sheet) {
        "more" -> MoreActions(state, book, close)
        "chapters" ->
            Sheet("目录", close) {
                ChapterDirectory(book, book.chapterPosition(r.id, state), inPlayer = true)
            }
        "marks" -> Sheet("书签", close) { Marks(book, state.positionMs, true) }
        "speed" ->
            Sheet("播放倍速", close) { SpeedOptions(state.speed, book.itemId, r.controls::speed) }
        "repeat" -> RepeatSheet(state, close)
        "timer" -> Sheet("睡眠定时", close) { TimerOptions(state) }
        "skip" -> Sheet("跳过片头片尾", close) { SkipOptions(book, state.positionMs) }
        "source" ->
            Sheet("播放来源", close) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val copy = r.local(book.itemId)
                    if (copy?.canSubstitute(book.mediaVersionId) == true && !state.finished) {
                        RowItem(
                            if (state.source == "离线") R.drawable.ic_check_circle_filled
                            else R.drawable.ic_offline_pin,
                            "播放已下载副本",
                            "有效至 ${day(copy.validUntil)} · ${sizeText(copy.bytes)}",
                            value = if (state.source == "离线") "当前" else null,
                        ) {
                            r.controls.switchToDownload(book.itemId)
                            close()
                        }
                        HorizontalDivider(
                            Modifier.padding(vertical = 9.dp),
                            color = colors.outlineVariant,
                        )
                    }
                    SourceOptions(if (state.source == "离线") null else r.prefs.playbackMode) {
                        r.controls.source(it)
                        close()
                    }
                }
            }
    }
}

@Composable
private fun FavoriteDirectory(order: FavoriteOrder, close: () -> Unit) {
    val r = reader
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Hint(if (order.hasMore) "第 ${order.index + 1} 条 · 后续按需加载" else "第 ${order.index + 1} 条 · 共 ${order.entries.size} 条", Modifier.weight(1f))
        TextButton({
            close()
            r.controls.stop()
            if (!r.playerBeside) r.back()
        }) {
            Text("结束连播")
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(order.index) { list.scrollToItem((order.index - 1).coerceAtLeast(0)) }
    LazyColumn(state = list, modifier = Modifier.fillMaxWidth().readingEdges(list)) {
        itemsIndexed(order.entries, key = { _, audio -> audio.track.trackId }) { index, audio ->
            RowItem(
                if (order.index == index && order.list == null) R.drawable.ic_favorite_filled
                else R.drawable.ic_play_arrow,
                audio.title,
                audio.album,
                value = clock(audio.track.durationMs),
                colored = order.index == index,
            ) {
                r.controls.selectFavorite(index)
                close()
            }
        }
    }
}

@Composable
fun SpeedOptions(value: Float, itemId: String? = null, select: (Float) -> Unit) {
    val r = reader
    var preview by remember { mutableStateOf<Float?>(null) }
    val current = preview ?: value
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            FilledTonalIconButton(
                { select(((current * 20).roundToInt() - 1) / 20f) },
                enabled = current > .5f,
            ) {
                ReaderIcon(R.drawable.ic_remove, "减速 0.05")
            }
            Text(
                speedText(current),
                Modifier.widthIn(min = 116.dp),
                fontSize = 33.sp,
                color = colors.primary,
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            )
            FilledTonalIconButton(
                { select(((current * 20).roundToInt() + 1) / 20f) },
                enabled = current < 3f,
            ) {
                ReaderIcon(R.drawable.ic_add, "加速 0.05")
            }
        }
        Slider(
            current,
            { preview = (it * 20).roundToInt() / 20f },
            steps = 49,
            valueRange = .5f..3f,
            onValueChangeFinished = {
                preview?.let(select)
                preview = null
            },
        )
        if (itemId != null) {
            SwitchRow(
                "这本书单独记倍速",
                itemId in r.prefs.titleSpeeds,
                "关闭时使用默认倍速 ${speedText(r.prefs.speed)}，调整会影响其他书",
            ) { separate ->
                r.preferences { prefs ->
                    val rates =
                        if (separate) prefs.titleSpeeds + (itemId to value)
                        else prefs.titleSpeeds - itemId
                    prefs.copy(titleSpeeds = rates)
                }
            }
        }
        val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 2f, 3f)
        val highlight = rememberHighlight()
        speeds.chunked(3).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { speed ->
                    FilledTonalButton(
                        { select(speed) },
                        with(highlight) {
                            Modifier.weight(1f)
                                .semantics { selected = speed == current }
                                .highlight(speed, speed == current, 28.dp)
                        },
                        colors =
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor =
                                    if (speed == current) colors.primaryContainer
                                    else colors.surfaceContainer,
                                contentColor =
                                    if (speed == current) colors.onPrimaryContainer
                                    else colors.onSurface,
                            ),
                    ) {
                        Text(speedText(speed))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimerOptions(state: PlayState) {
    val r = reader
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var custom by rememberSaveable { mutableStateOf(false) }
    var customChapters by rememberSaveable { mutableStateOf(false) }
    fun time(minutes: Int) {
        custom = false
        r.controls.timer(minutes = minutes)
        r.preferences { it.copy(lastTimerMinutes = minutes) }
        scope.launch { scroll.scrollTo(0) }
    }
    Column(Modifier.verticalScroll(scroll).panelHeight()) {
        state.sleepLabel?.let { sleepLabel ->
            Paper(color = colors.primaryContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.remainingSeconds?.let { "剩余 ${clock(it * 1000)}" } ?: sleepLabel,
                        Modifier.weight(1f),
                        fontWeight = FontWeight.Bold,
                        color = colors.onPrimaryContainer,
                    )
                    TextButton({
                        r.controls.timer()
                        r.sheet = null
                    }) {
                        Text("取消定时")
                    }
                }
                if (state.sleepUntil != null) {
                    SwitchRow("到时播完本章再停", state.finishTimerChapter) { enabled ->
                        r.preferences { it.copy(finishTimerChapter = enabled) }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        listOf(5, 10, 15).forEach { extra ->
                            FilledTonalButton(
                                { r.controls.extendTimer(extra) },
                                Modifier.weight(1f),
                                contentPadding = PaddingValues(5.dp),
                            ) {
                                Text("+ $extra 分钟", maxLines = 1)
                            }
                        }
                    }
                } else if (state.favoriteSleepStop != null && state.favorites != null) {
                    if (state.favorites.hasMore || state.favoriteSleepStop < state.favorites.entries.lastIndex)
                        TextButton({ r.controls.extendTimer(0) }) { Text("再听一条") }
                } else if (state.sleepAtMs != null) {
                    val end = state.sleepAtMs
                    Hint("将在全书 ${clock(end)} 处暂停", color = colors.onPrimaryContainer)
                    if (end < (state.timeline?.durationMs ?: 0L))
                        TextButton({ r.controls.extendTimer(0) }) { Text("再听一章") }
                }
            }
        }
        if (state.sleepLabel == null) BedtimeHistory()
        Section("按时间")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60).forEach { minutes ->
                FilledTonalButton(
                    { time(minutes) },
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp),
                ) {
                    Text("$minutes 分钟")
                }
            }
        }
        RowItem(R.drawable.ic_more_time, "自定义时长", value = "1 至 360 分钟") { custom = true }
        if (r.prefs.lastTimerMinutes !in listOf(15, 30, 60))
            TextButton({ time(r.prefs.lastTimerMinutes) }) {
                Text("沿用上次的 ${r.prefs.lastTimerMinutes} 分钟")
            }
        SleepFadeOptions()
        NightPlayerSwitch()
        val favorites = state.favorites != null
        Section(if (state.favorites?.list != null) "按书单选集" else if (favorites) "按收藏音频" else "按章节")
        Hint(
            when {
                state.loop != null -> "按集定时将结束片段复听。"
                favorites -> "含当前音频"
                else -> "含当前章"
            }
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf(1, 2, 3, 5).forEach { chapters ->
                FilledTonalButton(
                    {
                        r.controls.timer(chapters = chapters)
                        r.sheet = null
                    },
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp),
                ) {
                    Text(
                        if (favorites) {
                            if (chapters == 1) "本条" else "$chapters 条"
                        } else if (chapters == 1) "本章" else "$chapters 章"
                    )
                }
            }
        }
        RowItem(
            R.drawable.ic_format_list_numbered,
            if (favorites) "自定义音频条数" else "自定义章节数",
            value = if (favorites) "1 至 99 条" else "1 至 99 章",
        ) {
            customChapters = true
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
        RememberBedtimeSwitch()
    }
    if (customChapters)
        TextPrompt(
            if (state.favorites?.list != null) "按书单选集定时" else if (state.favorites != null) "按收藏音频定时" else "按章节定时",
            if (state.favorites != null) "从当前音频算起" else "从当前章节算起",
            "3",
            2,
            true,
            { customChapters = false },
        ) {
            r.controls.timer(chapters = (it.toIntOrNull() ?: 1).coerceIn(1, 99))
            r.sheet = null
        }
    if (custom)
        TextPrompt("定时播放", "分钟", r.prefs.lastTimerMinutes.toString(), 3, true, { custom = false }) {
            time((it.toIntOrNull() ?: 30).coerceIn(1, 360))
        }
}

@Composable
internal fun SleepFadeOptions() {
    val r = reader
    val options = listOf(0, 10, 30, 60, 120)
    Column(
        Modifier.padding(horizontal = 5.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Hint("睡眠定时结束前淡出")
        ChipLine(
            options.map { if (it == 0) "关闭" else "$it 秒" },
            options.indexOf(r.prefs.fadeSeconds),
        ) { index ->
            r.preferences { it.copy(fadeSeconds = options[index]) }
        }
    }
}

@Composable
private fun SkipOptions(book: Book, position: Long) {
    val r = reader
    val options = r.prefs.skip[book.itemId] ?: SkipSettings()
    var intro by rememberSaveable(book.itemId) { mutableIntStateOf(options.introSeconds) }
    var outro by rememberSaveable(book.itemId) { mutableIntStateOf(options.outroSeconds) }
    var revision by rememberSaveable(book.itemId) { mutableLongStateOf(options.revision) }
    var edited by rememberSaveable(book.itemId) { mutableStateOf(false) }
    var saving by remember(book.itemId) { mutableStateOf(false) }
    var hint by remember(book.itemId) { mutableStateOf<String?>(null) }
    LaunchedEffect(book.itemId, r.online) {
        hint = null
        if (r.online)
            attempt { r.vm.skips.refresh(r.connection, book.itemId) }
                .onFailure { hint = "暂时无法读取站点设置，正在使用本机设置。" }
    }
    LaunchedEffect(options, edited) {
        if (!edited) {
            intro = options.introSeconds
            outro = options.outroSeconds
            revision = options.revision
        }
    }
    val anchor = rememberSaveable(book.itemId) { position }
    val chapter = book.timeline?.chapter(anchor)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Hint("仅此专辑 · " + book.title, maxLines = 2)
        Hint(
            hint
                ?: when {
                    !r.online || options.pendingKey != null -> "联网后同步本机修改。"
                    else -> "片头片尾设置随账号同步。"
                }
        )
        val elapsed = chapter?.let { ((anchor - it.startMs) / 1000L).toInt() }
        val remaining = chapter?.let { ((it.endMs - anchor + 999) / 1000L).toInt() }
        if (chapter != null)
            Hint(
                "当前章  ${clock(anchor-chapter.startMs)} / ${clock(chapter.endMs-chapter.startMs)}",
                Modifier.padding(top = 8.dp),
                color = colors.primary,
            )
        SkipControl("片头", intro, elapsed) {
            if (!saving) {
                intro = it
                edited = true
            }
        }
        SkipControl("片尾", outro, remaining) {
            if (!saving) {
                outro = it
                edited = true
            }
        }
        if (chapter != null && (intro + outro) * 1000L >= chapter.endMs - chapter.startMs)
            Hint("当前章较短，将完整播放。", color = colors.tertiary)
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                {
                    intro = 0
                    outro = 0
                    edited = true
                },
                Modifier.weight(1f),
                enabled = !saving,
            ) {
                Text("重置")
            }
            ReaderButton(
                {
                    val change = SkipChange(revision, intro, outro)
                    saving = true
                    r.vm.launch {
                        try {
                            val result =
                                r.vm.skips.save(r.connection, book.itemId, change, r.online)
                            if (result == SkipResult.PENDING) r.vm.sync.schedule(r.id)
                            if (r.vm.accounts.current.value !== r.connection) return@launch
                            val message =
                                when (result) {
                                    SkipResult.SAVED -> "本专辑的跳过设置已同步"
                                    SkipResult.PENDING -> "已保存到本机，联网后同步"
                                    SkipResult.LOCAL -> "已保存到本机，本站暂不支持同步"
                                    SkipResult.CONFLICT -> "其他设备已修改设置，已读取最新值，请重新确认"
                                }
                            if (result == SkipResult.CONFLICT) {
                                edited = false
                                hint = message
                            } else {
                                if (
                                    r.sheet == "skip" &&
                                        r.controls.state.value.itemId == book.itemId
                                )
                                    r.sheet = null
                                r.notice(message)
                            }
                        } finally {
                            saving = false
                        }
                    }
                },
                Modifier.weight(1f),
                enabled = !saving,
            ) {
                Text(if (saving) "正在保存…" else "保存")
            }
        }
    }
}

@Composable
fun SourceOptions(selected: String?, change: (String) -> Unit) {
    PlaybackMode.entries.forEach { mode ->
        Row(
            Modifier.fillMaxWidth().clickable { change(mode.key) }.padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected == mode.key, { change(mode.key) })
            Column(Modifier.weight(1f)) {
                Text(mode.label, fontWeight = FontWeight.SemiBold)
                Hint(mode.tip)
            }
        }
    }
}

@Composable
private fun SkipControl(label: String, value: Int, sample: Int?, change: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$label  $value 秒",
            Modifier.weight(1f),
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
        )
        Action(R.drawable.ic_remove, "$label 减一秒", enabled = value > 0) { change(value - 1) }
        Action(R.drawable.ic_add, "$label 加一秒", enabled = value < 180) { change(value + 1) }
    }
    Slider(value.toFloat(), { change(it.roundToInt()) }, valueRange = 0f..180f)
    if (sample != null && sample in 1..180) {
        TextButton({ change(sample) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
            Text(if (label == "片头") "用当前进度设片头 · $sample 秒" else "用剩余时间设片尾 · $sample 秒")
        }
    }
}

@Composable
internal fun RememberBedtimeSwitch() {
    val r = reader
    SwitchRow("记住睡前位置", r.prefs.rememberBedtime, "关闭将清除记录。") { enabled ->
        r.preferences {
            it.copy(rememberBedtime = enabled, bedtime = it.bedtime.takeIf { enabled })
        }
    }
}
