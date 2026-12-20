package com.audnext.reader.data

import com.audnext.reader.domain.Listening
import java.time.LocalDate

/** One account report is authoritative for the entire interval, including silent days. */
internal data class ListeningWindow(
    val start: LocalDate,
    val end: LocalDate,
    val activity: List<DayTotal>,
    val books: Int,
)

internal fun Listening.dailyWindow(today: LocalDate, zone: String): ListeningWindow {
    require(days == null || days == series.size)
    require(series.size == 7 || series.size == 30)
    require(timeZone == null || timeZone == zone)
    // Labels omit the year. Anchor the ordered buckets to the server date, also across New Year
    // and daylight saving changes. Older sites may only provide the ordered series.
    val start = startDate?.let(LocalDate::parse) ?: today.minusDays(series.size - 1L)
    val activity =
        series.mapIndexedNotNull { offset, point ->
            if (point.listenedMs <= 0) null
            else DayTotal(start.plusDays(offset.toLong()).toString(), point.listenedMs, point.books)
        }.asReversed()
    return ListeningWindow(start, start.plusDays(series.size - 1L), activity, totals.books)
}
