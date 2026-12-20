package com.audnext.reader

import com.audnext.reader.domain.BedtimePoint
import org.junit.Assert.*
import org.junit.Test

class BedtimeTest {
    private val start = BedtimePoint("book", "v1", "纸上星辰", 120_000, 10L)

    @Test
    fun earlierNeverPrecedesTheStartOfTheTimer() {
        val record = requireNotNull(start.finish("book", "v1", 720_000))
        assertEquals(420_000L, record.earlier(5))
        assertNull(record.earlier(10))
        assertNull(record.earlier(-1))
        assertNull(start.finish("book", "v1", 120_000))
    }

    @Test
    fun positionsAreNeverMixedAcrossBooksOrAudioVersions() {
        assertNull(start.finish("book2", "v1", 720_000)?.stoppedAt)
        assertNull(start.finish("book", "v2", 720_000)?.stoppedAt)
        assertEquals(start, start.finish("book2", "v1", 20_000)?.start)
    }
}
