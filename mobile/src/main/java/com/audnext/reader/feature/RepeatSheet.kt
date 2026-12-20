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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import kotlin.math.roundToLong
import kotlinx.coroutines.*

@Composable
internal fun RepeatSheet(state: PlayState, close: () -> Unit) {
    val r = reader
    val layout = state.timeline ?: return
    val item = state.itemId ?: return
    val chapter = remember(item) { layout.chapter(state.positionMs) }
    val initial = state.loop
    var left by rememberSaveable(item) { mutableLongStateOf(initial?.start ?: chapter.startMs) }
    var right by rememberSaveable(item) { mutableLongStateOf(initial?.end ?: chapter.endMs) }
    var count by rememberSaveable(item) { mutableIntStateOf(initial?.count ?: 3) }
    val counts = listOf(2, 3, 5, 10, 0)
    val preview = ListeningLoop(left, right, count)
    val ok = preview.validFor(layout.durationMs)
    var expand by
        rememberSaveable(item) {
            mutableStateOf(
                left < chapter.startMs ||
                    right > chapter.endMs ||
                    chapter.endMs - chapter.startMs < 2_000L
            )
        }
    val rangeStart = if (expand) 0L else chapter.startMs
    val rangeEnd = if (expand) layout.durationMs else chapter.endMs
    val duration = rangeEnd - rangeStart
    fun adjustStart(at: Long) {
        left = at.coerceIn(0L, maxOf(right - 2_000L, 0L))
        if (left < rangeStart) expand = true
    }
    fun adjustEnd(at: Long) {
        right = at.coerceIn(minOf(left + 2_000L, layout.durationMs), layout.durationMs)
        if (right > rangeEnd) expand = true
    }
    Sheet("片段复听", close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 10.dp)) {
            if (initial != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint("正在第 ${initial.pass} 遍", Modifier.weight(1f), color = colors.primary)
                    TextButton({
                        r.controls.clearLoop()
                        close()
                    }) {
                        Text("结束复听")
                    }
                }
            }
            Text(
                chapter.title,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Hint("使用全书时间选择片段，至少两秒。", Modifier.padding(vertical = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilledTonalButton(
                    {
                        expand = false
                        left = chapter.startMs
                        right = chapter.endMs
                    },
                    Modifier.weight(1f),
                    enabled = chapter.endMs - chapter.startMs >= 2_000L,
                    contentPadding = PaddingValues(7.dp),
                ) {
                    Text("本章")
                }
                FilledTonalButton(
                    {
                        right =
                            state.positionMs.coerceAtLeast(2_000L).coerceAtMost(layout.durationMs)
                        left = (right - 30_000L).coerceAtLeast(0L)
                        expand = left < chapter.startMs || right > chapter.endMs
                    },
                    Modifier.weight(1f),
                    enabled = state.positionMs >= 2_000L,
                    contentPadding = PaddingValues(7.dp),
                ) {
                    Text("刚才 30 秒")
                }
                OutlinedButton(
                    { expand = true },
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(7.dp),
                ) {
                    Text("全书范围")
                }
            }
            Spacer(Modifier.height(12.dp))
            RangeSlider(
                value =
                    fraction(left - rangeStart, duration)..fraction(right - rangeStart, duration),
                onValueChange = { range ->
                    val a = rangeStart + (range.start.toDouble() * duration).roundToLong()
                    val b = rangeStart + (range.endInclusive.toDouble() * duration).roundToLong()
                    if (b - a >= 2000L) {
                        left = a
                        right = b
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Hint(clock(rangeStart))
                Hint(if (expand) "全书" else "当前章", color = colors.primary)
                Hint(clock(rangeEnd))
            }
            Endpoint(
                "起点 A",
                left,
                state.positionMs in 0..(right - 2_000L),
                { adjustStart(state.positionMs) },
                ::adjustStart,
            )
            Endpoint(
                "终点 B",
                right,
                state.positionMs >= left + 2_000L,
                { adjustEnd(state.positionMs) },
                ::adjustEnd,
            )
            Section("播放次数")
            ChipLine(counts.map { if (it == 0) "循环" else "$it 遍" }, counts.indexOf(count)) {
                count = counts[it]
            }
            Hint(
                when {
                    !ok -> "片段太短，请扩大复听范围。"
                    state.sleepAtMs != null -> "开始复听将取消按章节设置的睡眠定时。"
                    count == 0 -> "手动跳出片段或结束复听后恢复顺序播放。"
                    else -> "最后一遍结束后，将从终点继续播放。"
                },
                Modifier.padding(vertical = 12.dp),
                color = if (ok) muted else colors.error,
            )
            ReaderButton(
                {
                    r.controls.loop(item, left, right, count)
                    close()
                },
                Modifier.fillMaxWidth().heightIn(min = 49.dp),
                enabled = ok && state.error == null && !state.finished,
            ) {
                Icon(Icons.Outlined.Repeat, null, Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text("开始复听  ·  ${clock(right-left)}")
            }
        }
    }
}

@Composable
private fun Endpoint(
    name: String,
    time: Long,
    allowed: Boolean,
    mark: () -> Unit,
    adjust: (Long) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Hint(name)
            Text(clock(time), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Action(Icons.Outlined.Remove, "$name 减一秒", colors.primary) { adjust(time - 1000L) }
        Action(Icons.Outlined.Add, "$name 加一秒", colors.primary) { adjust(time + 1000L) }
        TextButton(mark, enabled = allowed, contentPadding = PaddingValues(4.dp)) { Text("当前位置") }
    }
}
