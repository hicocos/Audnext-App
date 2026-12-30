package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.Site
import com.audnext.reader.playback.PlayState
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PresenceTest {
    @Test
    fun onlyCurrentOutputCounts() {
        val active = PlayState(owner = "me", playing = true)
        assertEquals(PresenceState.Playing, presenceState("me", true, active))
        assertEquals(PresenceState.BackgroundPlaying, presenceState("me", false, active))
        assertEquals(PresenceState.Idle, presenceState("other", false, active))
        val buffering = active.copy(playing = false, playRequested = true)
        assertEquals(PresenceState.Foreground, presenceState("me", true, buffering))
        assertEquals(PresenceState.Idle, presenceState("me", false, buffering))
    }

    @Test
    fun heartbeatFollowsActivityAndDoesNotReplayOffline() = runTest {
        val states = MutableStateFlow<PresenceState?>(null)
        val signals = mutableListOf<String>()
        backgroundScope.launch {
            publishPresence(states) {
                signals += it.wire
                if (signals.size == 1) throw IOException()
            }
        }
        runCurrent()
        states.value = PresenceState.Idle
        runCurrent()
        assertTrue(signals.isEmpty())
        states.value = PresenceState.Foreground
        advanceTimeBy(60_001)
        assertEquals(listOf("foreground", "foreground"), signals)
        states.value = PresenceState.BackgroundPlaying
        advanceTimeBy(30_001)
        states.value = PresenceState.Idle
        advanceTimeBy(180_000)
        assertEquals(listOf("background_playing", "background_playing", "idle"), signals.drop(2))
        states.value = null
        advanceTimeBy(180_000)
        assertEquals(5, signals.size)
        states.value = PresenceState.Playing
        runCurrent()
        assertEquals("playing", signals.last())
        assertEquals(6, signals.size)
    }

    @Test
    fun optionalCapabilityAndBodylessPut() {
        assertFalse(json.decodeFromString<Site>("""{"name":"legacy"}""").presenceState)
        assertTrue(json.decodeFromString<Site>("""{"name":"new","presence_state":true}""").presenceState)
        MockWebServer().use { server ->
            val api = endpoints<ReaderApi>(server.url("/").toString().removeSuffix("/"), OkHttpClient())
            server.enqueue(MockResponse().setResponseCode(204))
            runBlocking { api.presence(PresenceState.BackgroundPlaying.wire) }
            val call = server.takeRequest()
            assertEquals("PUT", call.method)
            assertEquals("/api/v1/me/presence?client=android&state=background_playing", call.path)
            assertEquals(0L, call.bodySize)
        }
    }
}
