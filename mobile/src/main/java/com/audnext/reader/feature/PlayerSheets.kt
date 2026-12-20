@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    when (r.sheet) {
        "queue" -> QueueSheet(state, close)
        "chapters" -> Sheet("目录", close) { ChapterDirectory(book, state.positionMs, true) }
        "marks" -> Sheet("书签", close) { Marks(book, state.positionMs, true) }
        "speed" ->
            Sheet("播放倍速", close) { SpeedOptions(state.speed, book.itemId, r.controls::speed) }
        "jump" -> Sheet("跳到指定时间", close) { JumpTo(state) }
        "repeat" -> RepeatSheet(state, close)
        "share" -> ShareBook(book, state.positionMs, close)
        "timer" -> Sheet("睡眠定时", close) { TimerOptions(state) }
        "skip" -> Sheet("跳过片头片尾", close) { SkipOptions(book, state.positionMs) }
        "source" ->
            Sheet("播放来源", close) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val copy = r.local(book.itemId)
                    if (copy?.canSubstitute(book.mediaVersionId) == true && !state.finished) {
                        RowItem(
                            if (state.source == "离线") Icons.Rounded.CheckCircle
                            else Icons.Outlined.OfflinePin,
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
        "more" ->
            Sheet("更多操作", close) {
                LaunchedEffect(
                    book.itemId,
                    r.foregroundGeneration,
                    r.online,
                    r.site.downloadChannelOpen,
                ) {
                    if (r.online && r.site.downloadChannelOpen && r.local(book.itemId) == null)
                        attempt { r.connection.detail(book.itemId) }
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RowItem(Icons.Outlined.AutoStories, "书籍详情", book.title) { r.book(book.itemId) }
                    SoundEffectSetting { r.sheet = "effects" }
                    RowItem(Icons.AutoMirrored.Outlined.PlaylistAdd, "加入书单") {
                        close()
                        r.addToList = book
                    }
                    RowItem(Icons.Outlined.Subtitles, "字幕跟读", "选择本机 SRT、VTT 或 LRC 文件") {
                        r.go("captions")
                    }
                    RowItem(Icons.Outlined.AccessTime, "跳到指定时间", value = clock(state.positionMs)) {
                        r.sheet = "jump"
                    }
                    if (state.error == null && !state.finished)
                        RowItem(
                            Icons.Outlined.Repeat,
                            "片段复听",
                            "循环本章或自选起止点",
                            value = if (state.loop != null) "已开启" else null,
                        ) {
                            r.sheet = "repeat"
                        }
                    RowItem(Icons.Outlined.History, "本书收听明细") { r.go("activity/${book.itemId}") }
                    RowItem(Icons.Outlined.Share, "分享当前进度") { r.sheet = "share" }
                    if (r.local(book.itemId) != null) {
                        RowItem(Icons.Outlined.OfflinePin, "管理本机副本") {
                            close()
                            r.go("downloads")
                        }
                    } else if (r.mayDownload(book)) {
                        RowItem(Icons.Outlined.Download, "下载整书") {
                            close()
                            r.download(book)
                        }
                    }
                    RowItem(Icons.Outlined.SkipNext, "跳过片头片尾", "单独为这本书设置") { r.sheet = "skip" }
                    RowItem(
                        Icons.Outlined.GraphicEq,
                        "切换播放来源",
                        value = state.source,
                    ) {
                        r.sheet = "source"
                    }
                    RowItem(Icons.Outlined.Feedback, "反馈播放问题") {
                        r.go("report/player/${book.itemId}")
                    }
                    NightPlayerSwitch()
                    RowItem(Icons.Outlined.Settings, "播放设置") { r.go("preferences") }
                    RowItem(Icons.Outlined.StopCircle, "停止播放", colored = true) {
                        close()
                        r.controls.stop()
                        r.back()
                    }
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
                Icon(Icons.Outlined.Remove, "减速 0.05")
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
                Icon(Icons.Outlined.Add, "加速 0.05")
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
        speeds.chunked(3).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { speed ->
                    FilledTonalButton(
                        { select(speed) },
                        Modifier.weight(1f),
                        colors =
                            if (speed == current) ButtonDefaults.buttonColors()
                            else ButtonDefaults.filledTonalButtonColors(),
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
    var finish by rememberSaveable { mutableStateOf(state.sleepLabel == "到时播完本章") }
    var custom by rememberSaveable { mutableStateOf(false) }
    var customChapters by rememberSaveable { mutableStateOf(false) }
    fun time(minutes: Int) {
        r.controls.timer(minutes = minutes, finish = finish)
        r.preferences { it.copy(lastTimerMinutes = minutes) }
        r.sheet = null
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (state.sleepLabel != null) {
            Paper(color = colors.primaryContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.remainingSeconds?.let { "剩余 ${clock(it * 1000)}" }
                            ?: state.sleepLabel,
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
        SwitchRow("到时播完本章再停", finish) { finish = it }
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
        RowItem(Icons.Outlined.MoreTime, "自定义时长", value = "1 至 360 分钟") { custom = true }
        if (r.prefs.lastTimerMinutes !in listOf(15, 30, 60))
            TextButton({ time(r.prefs.lastTimerMinutes) }) {
                Text("沿用上次的 ${r.prefs.lastTimerMinutes} 分钟")
            }
        SleepFadeOptions()
        NightPlayerSwitch()
        Section("按章节")
        Hint(if (state.loop == null) "含当前章" else "按章节定时将结束片段复听。")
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
                    Text(if (chapters == 1) "本章" else "$chapters 章")
                }
            }
        }
        RowItem(Icons.Outlined.FormatListNumbered, "自定义章节数", value = "1 至 99 章") {
            customChapters = true
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
        RememberBedtimeSwitch()
    }
    if (customChapters)
        TextPrompt("按章节定时", "从当前章节算起", "3", 2, true, { customChapters = false }) {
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
    val anchor = rememberSaveable(book.itemId) { position }
    val chapter = book.timeline?.chapter(anchor)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Hint("仅本书生效")
        val elapsed = chapter?.let { ((anchor - it.startMs) / 1000L).toInt() }
        val remaining = chapter?.let { ((it.endMs - anchor + 999) / 1000L).toInt() }
        if (chapter != null)
            Hint(
                "当前章  ${clock(anchor-chapter.startMs)} / ${clock(chapter.endMs-chapter.startMs)}",
                Modifier.padding(top = 8.dp),
                color = colors.primary,
            )
        SkipControl("片头", intro, elapsed) { intro = it }
        SkipControl("片尾", outro, remaining) { outro = it }
        if (chapter != null && (intro + outro) * 1000L >= chapter.endMs - chapter.startMs)
            Hint("当前章较短，将完整播放。", color = colors.tertiary)
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                {
                    intro = 0
                    outro = 0
                },
                Modifier.weight(1f),
            ) {
                Text("重置")
            }
            ReaderButton(
                {
                    r.preferences { prefs ->
                        val next =
                            if (intro + outro == 0) prefs.skip - book.itemId
                            else prefs.skip + (book.itemId to SkipSettings(intro, outro))
                        prefs.copy(skip = next)
                    }
                    r.sheet = null
                },
                Modifier.weight(1f),
            ) {
                Text("保存")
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
private fun JumpTo(state: PlayState) {
    val r = reader
    val timeline = state.timeline ?: return
    val current = remember(timeline) { state.positionMs }
    val chapter = remember(timeline) { timeline.chapter(current) }
    var scope by remember { mutableIntStateOf(0) }
    val startMs = if (scope == 0) chapter.startMs else 0L
    val endMs = if (scope == 0) chapter.endMs else timeline.durationMs
    var value by remember(scope) { mutableStateOf(clock(current - startMs)) }
    val time = parseClock(value)
    val valid = time != null && time < endMs - startMs
    val target = startMs + (time ?: 0L)
    Column(Modifier.verticalScroll(rememberScrollState()).imePadding()) {
        Spacer(Modifier.height(10.dp))
        ChipLine(listOf("当前章节", "整本书"), scope) { scope = it }
        Spacer(Modifier.height(10.dp))
        FormInput(value, "时:分:秒 或 分:秒", maxLength = 16) {
            value = it.filter { ch -> ch.isDigit() || ch == ':' || ch == '：' }
        }
        Hint("可跳转范围  00:00 至 ${clock(endMs - startMs)}（不含终点）")
        Row(
            Modifier.fillMaxWidth().padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            for (delta in listOf(-10, -1, 1, 10)) {
                FilledTonalButton(
                    {
                        val base = if (valid) target - startMs else current - startMs
                        value = clock((base + delta * 1000L).coerceIn(0L, endMs - startMs - 1L))
                    },
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 9.dp),
                ) {
                    Text(if (delta > 0) "+$delta 秒" else "$delta 秒", maxLines = 1)
                }
            }
        }
        if (valid) {
            val result = timeline.chapter(target)
            Hint(
                "${result.title}  ·  ${clock(target - result.startMs)}",
                Modifier.padding(vertical = 10.dp),
                colors.primary,
            )
        } else Hint("请检查时间和范围", color = colors.error)
        ReaderButton(
            {
                r.controls.seek(target)
                r.sheet = null
            },
            Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp),
            enabled = valid,
        ) {
            Text("跳到这里")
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
        Action(Icons.Outlined.Remove, "$label 减一秒", enabled = value > 0) { change(value - 1) }
        Action(Icons.Outlined.Add, "$label 加一秒", enabled = value < 180) { change(value + 1) }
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
