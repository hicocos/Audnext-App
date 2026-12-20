package com.audnext.reader

import com.audnext.reader.domain.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackAssistTest {
    @Test
    fun sleepFadeRespectsSpeedOnlyForMediaDeadlines() {
        assertEquals(.5f, sleepGain(30, 15000L, null, 2f), .0001f)
        assertEquals(.25f, sleepGain(30, null, 15000L, 2f), .0001f)
        assertEquals(1f, sleepGain(0, 0L, null, 1f), .0001f)
        assertEquals(1f, sleepGain(60, null, null, 1f), .0001f)
        assertEquals(0f, sleepGain(15, -100L, null, 1f), .0001f)
    }

    @Test
    fun repeatedFastForwardOffersOneReturnPoint() {
        val first = SeekReturn.after(null, 1000L, 16000L, 100L)
        val second = requireNotNull(SeekReturn.after(first, 16300L, 31300L, 400L))
        assertEquals(1000L, second.positionMs)
        assertTrue(second.valid(12399L))
        assertFalse(second.valid(12400L))
        assertNull(SeekReturn.after(second, 31300L, 1300L, 500L))
        assertEquals(40000L, SeekReturn.after(second, 40000L, 55000L, 10400L)?.positionMs)
    }

    @Test
    fun loopsHaveAnExclusiveEndAndFiniteCount() {
        val loop = ListeningLoop(12000L, 22000L, 2)
        assertTrue(loop.validFor(22000L))
        assertTrue(loop.covers(loop.start))
        assertFalse(loop.covers(loop.end))
        assertEquals(2, loop.nextPass()?.pass)
        assertNull(loop.nextPass()?.nextPass())
        assertFalse(loop.copy(end = 12500L).validFor(22000L))
        assertFalse(loop.validFor(18000L))
        assertNotNull(loop.copy(count = 0, pass = 999).nextPass())
    }
}
