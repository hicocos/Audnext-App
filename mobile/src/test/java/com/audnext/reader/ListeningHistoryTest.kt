package com.audnext.reader

import com.audnext.reader.domain.*
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ListeningHistoryTest {
    @Test
    fun naturalOrderAcceptsVeryLongChapterNumbers() {
        val long = "第" + "8".repeat(80) + "章"
        val titles = listOf(long, "第010章", "第2章", "第100章", "第001章")
        assertEquals(listOf("第001章", "第2章", "第010章", "第100章", long), titles.sortedWith(AudioFileOrder))
        assertTrue(AudioFileOrder.compare("VOL1-part02", "vol1-part9") < 0)
    }

    @Test
    fun localDaysUseElapsedListeningTimeAcrossMidnight() {
        val end = Instant.parse("2026-12-19T16:00:04Z").toEpochMilli()
        assertEquals(
            mapOf("2026-12-19" to 6000L, "2026-12-20" to 4000L),
            listeningDays(end, 10000L, ZoneId.of("Asia/Shanghai")),
        )
        assertTrue(listeningDays(end, 0).isEmpty())
    }
}
