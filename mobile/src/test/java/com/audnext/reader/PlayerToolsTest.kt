package com.audnext.reader

import com.audnext.reader.feature.PlayerTool.*
import com.audnext.reader.feature.playerToolRows
import org.junit.Assert.*
import org.junit.Test

class PlayerToolsTest {
    private val order = listOf(CHAPTERS, SPEED, TIMER, EFFECTS, BOOKMARKS, MORE)

    @Test
    fun phoneAndWidePlayerKeepTheSameSixButtons() {
        for (width in listOf(288, 296, 336, 360, 440, 800)) {
            assertEquals(listOf(order), playerToolRows(width))
        }
        assertEquals(
            listOf("chapters", "speed", "timer", "effects", "marks", "more"),
            order.map { it.panel },
        )
    }

    @Test
    fun narrowPanesKeepTheOrderAndTouchTargets() {
        assertEquals(order.chunked(3), playerToolRows(287))
        for (width in 48..640) {
            val rows = playerToolRows(width)
            assertEquals(order, rows.flatten())
            assertTrue(rows.all { it.size * 48 <= width })
        }
    }
}
