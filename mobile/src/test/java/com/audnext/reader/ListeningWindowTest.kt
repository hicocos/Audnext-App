package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.DayTotal
import com.audnext.reader.data.dailyWindow
import com.audnext.reader.domain.Listening
import com.audnext.reader.domain.ListeningRow
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ListeningWindowTest {
    private val today = LocalDate.of(2027, 1, 4)
    private val zone = "Asia/Shanghai"
    private val empty = ListeningRow(0)
    private val silent = Listening(empty, empty, List(30) { empty }, emptyList())

    @Test
    fun webSeriesUsesServerCalendarAndDistinctBookCountAcrossNewYear() {
        val points = (0..6).joinToString(",") { i ->
            val count = if (i == 1 || i == 5) 1 else 0
            """{"books":$count,"listeners":$count,"listened_ms":${count * 65000},"label":"MM/DD"}"""
        }
        val report = json.decodeFromString<Listening>(
            """{"days":7,"time_zone":"Asia/Shanghai","start_date":"2026-12-29",
                "totals":{"listened_ms":130000,"books":1},"previous":{"listened_ms":0},
                "series":[$points],"top":[]}"""
        )
        val window = report.dailyWindow(today.plusDays(1), zone)
        assertEquals(today, window.end)
        assertEquals(listOf(DayTotal("2027-01-03", 65000, 1), DayTotal("2026-12-30", 65000, 1)), window.activity)
        assertEquals(1, window.books)
    }

    @Test
    fun zeroDaysAreAuthoritativeAndOlderReportsRemainUsable() {
        val window = silent.dailyWindow(today, zone)
        assertTrue(window.activity.isEmpty())
        assertEquals(today.minusDays(29), window.start)
        assertEquals(today, window.end)
    }

    @Test
    fun rejectHourlyPartialAndWrongZoneSeries() {
        for (report in listOf(
            silent.copy(series = listOf(empty), days = 1),
            silent.copy(series = List(29) { empty }, days = 30),
            silent.copy(timeZone = "UTC"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { report.dailyWindow(today, zone) }
        }
    }
}
