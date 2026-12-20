@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

internal fun elapsedText(ms: Long): String {
    val secs = ms.coerceAtLeast(0) / 1_000
    val minutes = secs / 60
    val hours = minutes / 60
    return when {
        hours > 0 -> "$hours 小时 ${minutes % 60} 分钟"
        minutes > 0 -> "$minutes 分钟"
        ms > 0L -> "${secs.coerceAtLeast(1)} 秒"
        else -> "0 分钟"
    }
}

@Composable
internal fun today(): LocalDate {
    val generation = reader.foregroundGeneration
    var day by remember(generation) { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(generation) {
        while (isActive) {
            delay(30_000)
            day = LocalDate.now()
        }
    }
    return day
}

@Composable
private fun listenTotals(first: LocalDate): List<DayTotal> {
    val r = reader
    val totals by
        remember(r, first) { r.vm.history.totals(r.id, first.toString()) }
            .collectAsStateWithLifecycle(emptyList())
    return totals
}

@Composable
internal fun DailySummary() {
    val r = reader
    val day = today()
    val totals = listenTotals(day)
    val ms = totals.firstOrNull { it.day == day.toString() }?.milliseconds ?: 0L
    val goal = r.prefs.dailyGoalMinutes
    Paper(Modifier.padding(vertical = 5.dp).clip(round).clickable { r.go("journal") }) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Box(Modifier.size(49.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { fraction(ms, goal * 60_000L) },
                    modifier = Modifier.fillMaxSize(),
                    trackColor = colors.secondaryContainer,
                    strokeWidth = 4.dp,
                )
                Icon(
                    if (goal > 0 && ms >= goal * 60_000L) Icons.Rounded.Done
                    else Icons.Outlined.Headphones,
                    null,
                    tint = colors.primary,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("今日收听  ${elapsedText(ms)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Hint(
                    when {
                        goal == 0 -> "设置每日目标，查看收听足迹"
                        ms >= goal * 60_000L -> "已达成 $goal 分钟目标"
                        else -> "距离 $goal 分钟目标还差 ${elapsedText(goal * 60_000L - ms)}"
                    }
                )
            }
            Icon(Icons.Outlined.ChevronRight, "收听足迹", tint = muted)
        }
    }
}

@Composable
internal fun ListeningJournal() {
    val r = reader
    val day = today()
    val activity = listenTotals(day.minusDays(29)).filter { it.day <= day.toString() }
    val recent = activity.associateBy { it.day }
    val goal = r.prefs.dailyGoalMinutes
    val current = recent[day.toString()]?.milliseconds ?: 0L
    val last7 = (6 downTo 0).map { day.minusDays(it.toLong()) }
    val days = last7.map { recent[it.toString()]?.milliseconds ?: 0L }
    val target = goal * 60_000L
    val high = maxOf(1L, days.max(), target)
    val labels = listOf("一", "二", "三", "四", "五", "六", "日")
    val format = remember { DateTimeFormatter.ofPattern("M 月 d 日", Locale.CHINA) }
    var chosen by rememberSaveable(day) { mutableIntStateOf(6) }
    var goals by rememberSaveable { mutableStateOf(false) }
    Column {
        Header("本机收听足迹") {
            Action(Icons.Outlined.CalendarMonth, "收听日历") { r.go("calendar/$day") }
            Action(Icons.Outlined.TrackChanges, "设置每日目标") { goals = true }
        }
        LazyColumn(contentPadding = PaddingValues(start = indent, end = indent, bottom = 28.dp)) {
            item {
                Paper(color = colors.primaryContainer) {
                    Row(
                        Modifier.padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Hint("今日收听", color = colors.onPrimaryContainer)
                            Text(
                                elapsedText(current),
                                fontSize = 26.sp,
                                lineHeight = 34.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onPrimaryContainer,
                                modifier = Modifier.padding(vertical = 6.dp),
                            )
                        }
                        FilledTonalButton({ goals = true }) {
                            Text(if (goal > 0) "目标 $goal 分钟" else "设置目标")
                        }
                    }
                    if (goal > 0) {
                        ProgressLine(
                            current,
                            target,
                            Modifier.padding(horizontal = 5.dp, vertical = 10.dp),
                        )
                        Hint(
                            if (current >= target) "今天的目标已达成"
                            else "再听 ${elapsedText(target-current)} 即可达成目标",
                            Modifier.padding(horizontal = 5.dp),
                            color = colors.onPrimaryContainer,
                        )
                    }
                }
                BedtimeHistory()
                Section("近 7 天", "收听日历") { r.go("calendar/$day") }
                Paper {
                    Text(
                        "共 ${elapsedText(days.sum())}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        modifier = Modifier.padding(5.dp),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        last7.forEachIndexed { i, date ->
                            val value = days[i]
                            val text = "${date.format(format)} 收听 ${elapsedText(value)}"
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(11.dp))
                                    .clickable { chosen = i }
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = text
                                        selected = chosen == i
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier.fillMaxWidth().height(112.dp),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    val color =
                                        when {
                                            value == 0L -> colors.outlineVariant
                                            i == chosen -> colors.primary
                                            else -> colors.primary.copy(alpha = .38f)
                                        }
                                    Box(
                                        Modifier.width(21.dp)
                                            .height(
                                                (fraction(value, high) * 109)
                                                    .coerceAtLeast(if (value > 0L) 8f else 3f)
                                                    .dp
                                            )
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(color)
                                    )
                                }
                                Text(
                                    if (i == 6) "今" else labels[date.dayOfWeek.value - 1],
                                    color = if (i == chosen) colors.primary else muted,
                                    modifier = Modifier.padding(vertical = 9.dp),
                                    textAlign = TextAlign.Center,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                    val selected = last7[chosen]
                    Hint(
                        "${selected.format(format)}  ·  ${elapsedText(days[chosen])}  ·  ${recent[selected.toString()]?.titles ?: 0} 本",
                        Modifier.padding(start = 5.dp, top = 6.dp),
                    )
                }
                Section("近 30 天")
                Paper {
                    Text(
                        "${activity.size} 天有收听记录",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(5.dp),
                    )
                    Hint(
                        "累计 ${elapsedText(activity.sumOf { it.milliseconds })}" +
                            if (goal == 0) ""
                            else "  ·  ${activity.count { it.milliseconds >= target }} 天达到当前目标",
                        Modifier.padding(5.dp),
                    )
                }
            }
            if (activity.isNotEmpty()) item { Section("每日记录") }
            items(activity, key = { it.day }) { total ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(onClickLabel = "查看当天收听的书") { r.go("calendar/${total.day}") }
                        .padding(horizontal = 4.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        LocalDate.parse(total.day).format(format),
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                    )
                    Hint("${total.titles} 本", Modifier.padding(horizontal = 15.dp))
                    Text(
                        elapsedText(total.milliseconds),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(19.dp), tint = muted)
                }
            }
        }
    }
    if (goals)
        Sheet("每日收听目标", { goals = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint("目标保存在这台设备上，达到目标后可以继续收听。")
                for (value in listOf(0, 10, 15, 20, 30, 45, 60, 90, 120)) {
                    RowItem(
                        if (goal == value) Icons.Rounded.CheckCircle
                        else Icons.Outlined.RadioButtonUnchecked,
                        if (value == 0) "关闭" else "$value 分钟",
                    ) {
                        r.preferences { it.copy(dailyGoalMinutes = value) }
                        goals = false
                    }
                }
            }
        }
}

@Composable
internal fun BedtimeHistory() {
    val r = reader
    val record = r.prefs.bedtime?.takeIf { r.prefs.rememberBedtime } ?: return
    val start = record.start
    val title = start.title
    var expanded by rememberSaveable(start.createdAt) { mutableStateOf(false) }
    val stamp =
        remember(start) {
            java.time.Instant.ofEpochMilli(start.createdAt)
                .atZone(java.time.ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm", Locale.CHINA))
        }
    fun listen(at: Long) {
        if (r.usingDownloads && r.local(start.bookId)?.canSubstitute(start.version) != true) {
            r.notice("请联网后回听，或下载相同版本")
            return
        }
        r.sheet = null
        r.play(start.bookId, at, version = start.version)
    }
    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = 8.dp)
            .background(colors.surfaceContainerLow, round)
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = if (expanded) "收起回听" else "查看回听位置") {
                    expanded = !expanded
                }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.Bedtime, null, tint = colors.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("睡前回听", fontWeight = FontWeight.Bold)
                Hint("$title · ${clock(start.positionMs)}", maxLines = 2)
            }
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                null,
                tint = muted,
            )
        }
        if (expanded) {
            val end = record.stoppedAt
            Hint("$stamp 设定" + if (end != null) " · 在 ${clock(end)} 停止" else "")
            if (end != null) {
                val earlier =
                    listOf(5, 10, 15, 30).mapNotNull { mins ->
                        record.earlier(mins)?.let { mins to it }
                    }
                if (earlier.isNotEmpty()) {
                    Hint("从停止前多久开始听", Modifier.padding(top = 12.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        earlier.forEach { (mins, ms) ->
                            AssistChip({ listen(ms) }, { Text("$mins 分钟") })
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderButton(
                    { listen(start.positionMs) },
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                    Text("从定时起点听")
                }
                TextButton({
                    r.preferences {
                        it.copy(bedtime = it.bedtime.takeUnless { old -> old == record })
                    }
                }) {
                    Text("清除记录")
                }
            }
        }
    }
}
