package com.audnext.reader

import com.audnext.reader.data.Preferences
import com.audnext.reader.domain.listeningPercent
import com.audnext.reader.playback.PlayState
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PlayerDisplayTest {
    @Test
    fun longBookUsesPositionRatherThanChapterNumber() {
        val duration = 3047L * 120_000
        assertEquals("0%", listeningPercent(0, duration))
        assertEquals("<0.01%", listeningPercent(1, duration))
        assertEquals("0.10%", listeningPercent(369_000, duration))
        assertEquals("50.00%", listeningPercent(duration / 2, duration))
        assertEquals(">99.99%", listeningPercent(duration - 1, duration))
        assertEquals("100%", listeningPercent(duration, duration))
        assertEquals("—", listeningPercent(1, null))
    }

    @Test
    fun switchingFinishModePreservesTheCurrentDeadline() {
        val timer = PlayState(sleepUntil = 120_000, sleepRemaining = 77)
        assertEquals("定时", timer.sleepLabel)
        val finish = timer.copy(finishTimerChapter = true)
        assertEquals("到时播完本章", finish.sleepLabel)
        assertEquals(timer.sleepUntil, finish.sleepUntil)
        assertEquals(timer.remainingSeconds, finish.remainingSeconds)
        assertEquals(timer, finish.copy(finishTimerChapter = false))
        val chapter = finish.copy(sleepUntil = null, sleepAtMs = 90_000, sleepChapterLabel = "本章结束")
        assertEquals("本章结束", chapter.sleepLabel)
        assertNull(chapter.copy(sleepAtMs = null).sleepLabel)
    }

    @Test
    fun olderSettingsStartDisabledAndRememberTheChoice() {
        val old = Json.decodeFromString<Preferences>("{}")
        assertFalse(old.finishTimerChapter)
        val saved = Json.encodeToString(old.copy(finishTimerChapter = true))
        assertTrue(Json.decodeFromString<Preferences>(saved).finishTimerChapter)
    }
}
