@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

@Composable
internal fun ListeningCalendar(requested: String) {
    val r = reader
    val dao = r.vm.history
    val day = today()
    var deviceOnly by rememberSaveable(r.id) { mutableStateOf(false) }
    val report = if (deviceOnly) null else footprint(day)
    val synced = report?.value
    val local = deviceOnly || report.useLocalDays
    val current = synced?.end ?: day
    var dateText by rememberSaveable(requested) { mutableStateOf(requested) }
    val chosen = remember(dateText) { runCatching { LocalDate.parse(dateText) }.getOrNull() }
    val date = (chosen ?: current).coerceIn(synced?.start ?: LocalDate.MIN, current)
    val month = YearMonth.from(date)
    val first by remember(r) { dao.firstDay(r.id) }.collectAsStateWithLifecycle(null)
    val earliest = YearMonth.from(synced?.start ?: first?.let(LocalDate::parse) ?: current)
    val totals =
        if (synced != null) synced.activity.filter { it.day.startsWith("$month-") }
        else if (!local) emptyList()
        else key(month) {
            remember(r, month) {
                    dao.month(
                        r.id,
                        month.atDay(1).toString(),
                        month.plusMonths(1).atDay(1).toString(),
                    )
                }
                .collectAsStateWithLifecycle(emptyList())
                .value
        }
    val activity =
        if (!local) emptyList()
        else key(date) {
            remember(r, date) { dao.onDay(r.id, date.toString()) }
                .collectAsStateWithLifecycle(emptyList())
                .value
        }
    val format = remember { DateTimeFormatter.ofPattern("M 月 d 日", Locale.CHINA) }
    var menu by remember { mutableStateOf("") }
    fun move(direction: Long) {
        val target = month.plusMonths(direction)
        dateText =
            minOf(current, target.atDay(minOf(target.lengthOfMonth(), date.dayOfMonth))).toString()
    }
    Column(Modifier.fillMaxSize()) {
        Header("收听日历") {
            if (date != current) TextButton({ dateText = current.toString() }) { Text("今天") }
            if (local && first != null) Action(R.drawable.ic_more_vert, "管理本机记录") { menu = "manage" }
        }
        if (r.online && (deviceOnly || !local))
            Box(Modifier.fillMaxWidth().padding(horizontal = indent, vertical = 4.dp)) {
                ChipLine(listOf("已同步", "本机记录"), if (deviceOnly) 1 else 0) {
                    deviceOnly = it == 1
                    menu = ""
                }
            }
        if (!local && synced == null) {
            report?.Content {}
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = indent, end = indent, bottom = 22.dp),
        ) {
            item {
                if (local && (!deviceOnly || !r.online))
                    Hint("当前显示本机记录", Modifier.padding(vertical = 6.dp))
                if (synced != null && report.failure != null)
                    Hint("刷新失败，显示上次同步的足迹", Modifier.padding(vertical = 6.dp))
                Paper {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Action(R.drawable.ic_chevron_left, "上个月", enabled = month > earliest) {
                            move(-1)
                        }
                        Text(
                            "${month.year} 年 ${month.monthValue} 月",
                            Modifier.weight(1f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Action(
                            R.drawable.ic_chevron_right,
                            "下个月",
                            enabled = month < YearMonth.from(current),
                        ) {
                            move(1)
                        }
                    }
                    MonthGrid(current, date, synced?.start, totals, r.prefs.dailyGoalMinutes) {
                        dateText = it.toString()
                    }
                    HorizontalDivider(
                        color = colors.outlineVariant,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                    val period =
                        if (synced == null) "本月"
                        else {
                            val from = maxOf(synced.start, month.atDay(1))
                            val to = minOf(synced.end, month.atEndOfMonth())
                            if (from == to) from.format(format)
                            else "${from.monthValue} 月 ${from.dayOfMonth}–${to.dayOfMonth} 日"
                        }
                    Text("$period · 收听 ${totals.size} 天", fontWeight = FontWeight.Bold)
                    val goal = r.prefs.dailyGoalMinutes
                    Hint(
                        "累计 ${elapsedText(totals.sumOf { it.milliseconds })}" +
                            if (goal > 0)
                                " · ${totals.count {it.milliseconds>=goal*60000L}} 天达到当前目标"
                            else "",
                        Modifier.padding(top = 4.dp),
                    )
                }
                Section(
                    when (date) {
                        current -> "今天听过"
                        current.minusDays(1) -> "昨天听过"
                        else -> "${date.format(format)} 听过"
                    }
                )
                val selected = totals.find { it.day == date.toString() }
                if (selected == null) Hint("这一天没有收听记录", Modifier.padding(vertical = 8.dp))
                else
                    Hint(
                        "${selected.titles} 本 · 共 ${elapsedText(selected.milliseconds)}",
                        Modifier.padding(bottom = 9.dp),
                    )
                if (synced != null) {
                    Hint("近 30 天已同步的可见书目", Modifier.padding(vertical = 6.dp))
                }
            }
            items(activity, key = { it.bookId }) { record ->
                val book = record.book ?: r.local(record.bookId)?.book()
                if (book != null)
                    BookRow(
                        book,
                        detail = "收听 ${elapsedText(record.milliseconds)}",
                        play = { r.play(record.bookId) },
                    )
                else
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReaderIcon(R.drawable.ic_headphones, null, tint = muted)
                        Hint("书籍资料不可用", Modifier.weight(1f).padding(horizontal = 10.dp))
                        Hint(elapsedText(record.milliseconds))
                    }
            }
        }
    }
    if (!local) return
    when (menu) {
        "manage" ->
            Sheet("管理本机记录", { menu = "" }) {
                Hint("仅清除本机统计。已同步的足迹、进度和书签都会保留。")
                if (activity.isNotEmpty())
                    RowItem(R.drawable.ic_event_busy, "清除 ${date.format(format)} 的足迹") {
                        menu = "day"
                    }
                RowItem(R.drawable.ic_delete, "清除全部本机足迹", colored = true) { menu = "all" }
            }
        "day",
        "all" -> {
            val all = menu == "all"
            Confirm(
                if (all) "清除全部本机足迹" else "清除当天足迹",
                "将移除" +
                    (if (all) "当前账号在此设备上的所有收听时长统计" else "${date.format(format)} 的时长统计") +
                    "。原有进度和书签会保留。此操作无法撤销。",
                "确认清除",
                { menu = "" },
            ) {
                r.vm.launch("已清除所选足迹") {
                    dao.clearListening(r.id, if (all) null else date.toString())
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(
    today: LocalDate,
    date: LocalDate,
    first: LocalDate?,
    values: List<DayTotal>,
    goal: Int,
    pick: (LocalDate) -> Unit,
) {
    val month = YearMonth.from(date)
    val leading = month.atDay(1).dayOfWeek.value - 1
    val weeks = (leading + month.lengthOfMonth() + 6) / 7
    val totals = remember(values) { values.associateBy { it.day } }
    val maximum = if (goal > 0) goal * 60_000L else values.maxOfOrNull { it.milliseconds } ?: 1L
    Row(Modifier.fillMaxWidth()) {
        "一二三四五六日"
            .forEach {
                Text(
                    it.toString(),
                    Modifier.weight(1f).padding(vertical = 8.dp),
                    fontSize = 13.sp,
                    color = muted,
                    textAlign = TextAlign.Center,
                )
            }
    }
    repeat(weeks) { week ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { column ->
                val number = week * 7 + column - leading + 1
                if (number !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                else {
                    val day = month.atDay(number)
                    val ms = totals[day.toString()]?.milliseconds ?: 0L
                    val chosen = day == date
                    val selectable = day <= today && (first == null || day >= first)
                    val tint =
                        when {
                            chosen -> colors.primary
                            ms > 0 ->
                                colors.primary.copy(alpha = .08f + .20f * fraction(ms, maximum))
                            else -> Color.Transparent
                        }
                    val active = if (chosen) colors.onPrimary else colors.primary
                    val ink =
                        when {
                            chosen -> colors.onPrimary
                            !selectable -> muted.copy(alpha = .4f)
                            day == today -> colors.primary
                            else -> colors.onSurface
                        }
                    val reached = goal > 0 && ms >= maximum
                    Box(
                        Modifier.weight(1f)
                            .heightIn(min = 45.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .clickable(enabled = selectable) { pick(day) }
                            .semantics(mergeDescendants = true) {
                                selected = chosen
                                contentDescription = "${day.monthValue}月${day.dayOfMonth}日"
                                stateDescription =
                                    if (!selectable) "不在统计范围"
                                    else if (ms > 0)
                                        "收听 ${elapsedText(ms)}" + if (reached) "，目标已达成" else ""
                                    else "没有记录"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.padding(2.dp)
                                .fillMaxWidth()
                                .heightIn(min = 40.dp)
                                .background(tint, RoundedCornerShape(11.dp)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                number.toString(),
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                color = ink,
                                fontWeight =
                                    if (day == today || chosen) FontWeight.Bold
                                    else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(3.dp))
                            Box(
                                Modifier.width(if (reached) 13.dp else 5.dp)
                                    .height(4.dp)
                                    .background(
                                        if (ms > 0) active else Color.Transparent,
                                        CircleShape,
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}
