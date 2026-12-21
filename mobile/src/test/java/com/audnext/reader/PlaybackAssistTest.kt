package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.Preferences
import com.audnext.reader.domain.*
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class PlaybackAssistTest {
    @Test
    fun upgradingDropsTheStreamingRestrictionAndPreservesDownloadAndPlaybackChoices() {
        val previous =
            json.decodeFromString<Preferences>(
                """{"unmetered_streams":true,"wifi_only":true,"skip_silence":true,"speed":1.5}"""
            )
        assertFalse(Preferences().continueDuringInterruptions)
        assertFalse(previous.continueDuringInterruptions)
        assertTrue(previous.wifiOnly)
        assertTrue(previous.skipSilence)
        assertEquals(1.5f, previous.speed)
        assertFalse(json.encodeToString(previous).contains("unmetered_streams"))
    }

    @Test
    fun simultaneousPlaybackIsOptInAndCanBeTurnedOffAgain() {
        val previous = Preferences(wifiOnly = true, skipSilence = true, speed = 1.5f)
        val enabled = previous.copy(continueDuringInterruptions = true)
        val restored = json.decodeFromString<Preferences>(json.encodeToString(enabled))
        assertTrue(restored.continueDuringInterruptions)
        assertEquals(previous, restored.copy(continueDuringInterruptions = false))
    }

    @Test
    fun sleepFadeRespectsSpeedOnlyForMediaDeadlines() {
        assertEquals(.5f, sleepGain(30, 15000L, null, 2f), .0001f)
        assertEquals(.25f, sleepGain(30, null, 15000L, 2f), .0001f)
        assertEquals(1f, sleepGain(0, 0L, null, 1f), .0001f)
        assertEquals(1f, sleepGain(60, null, null, 1f), .0001f)
        assertEquals(0f, sleepGain(15, -100L, null, 1f), .0001f)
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
