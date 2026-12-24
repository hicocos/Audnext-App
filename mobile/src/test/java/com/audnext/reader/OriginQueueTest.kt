package com.audnext.reader

import com.audnext.reader.domain.Chapter
import com.audnext.reader.playback.OriginPlayer
import com.audnext.reader.playback.OriginQueue
import org.junit.Assert.*
import org.junit.Test

class OriginQueueTest {
    private val chapters = List(103) { Chapter("id-$it", "第 $it 章", it * 1000L, (it + 1) * 1000L) }

    @Test
    fun customPagesAreBoundedAndNeverWrapAround() {
        val queue = OriginQueue("书", chapters)
        assertEquals(0..49, queue.pageIndices(0, Int.MAX_VALUE))
        assertEquals(50..99, queue.pageIndices(1, 50))
        assertEquals(100..102, queue.pageIndices(2, 50))
        assertEquals(10..19, queue.pageIndices(1, 10))
        for (page in listOf(-1, 3, Int.MAX_VALUE))
            assertTrue(queue.pageIndices(page, 50).isEmpty())
        assertTrue(queue.pageIndices(0, 0).isEmpty())
        assertTrue(OriginQueue("书", emptyList()).pageIndices(0, 50).isEmpty())
    }

    @Test
    fun onlyTheDisplayedOrderAndListMaySelectAnItem() {
        val queue = OriginQueue("同名书", chapters)
        val id = queue.mediaId(84)
        assertEquals(84, queue.indexOf(id))
        assertEquals(84, queue.indexOf(id, OriginPlayer.CURRENT))
        assertNull(queue.indexOf(id, OriginPlayer.LOCAL))
        assertNull(queue.indexOf(id, OriginPlayer.FAVORITES))
        assertNull(OriginQueue("同名书", chapters).indexOf(id))
        assertFalse(id.contains("同名书"))
        assertFalse(id.contains("id-84"))
        for (index in listOf("-1", "084", "103", "4294967296", "wrong"))
            assertNull(queue.indexOf(id.replace(":84~", ":$index~")))
        assertNull(queue.indexOf(id + "/extra"))
        assertNull(queue.indexOf("account|book"))
    }
}
