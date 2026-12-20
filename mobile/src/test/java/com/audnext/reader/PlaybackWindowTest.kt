package com.audnext.reader

import com.audnext.reader.core.canonicalBody
import com.audnext.reader.core.json
import com.audnext.reader.data.ApiFailure
import com.audnext.reader.domain.*
import com.audnext.reader.playback.*
import java.net.SocketException
import javax.net.ssl.SSLException
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PlaybackWindowTest {
    private val first = Track("one", 0, 75_000)
    private val second = Track("two", 75_000, 60_000)
    private val book = Timeline("version", 135_000, listOf(first, second))
    private val session =
        Session(
            "session",
            "device",
            "item",
            "version",
            "branch",
            "active",
            "progress",
            1,
            book.position(0),
            "2030-01-01T00:00:00Z",
            "2030-02-01T00:00:00Z",
        )
    private val manifest =
        MediaResource(
            "manifests",
            "/api/v1/media/stream",
            null,
            "application/vnd.apple.mpegurl",
            30_000,
            60_000,
        )
    private val playback =
        Playback(
            "ready",
            "transcode",
            "target",
            session,
            book,
            book.position(30_000),
            listOf(manifest),
        )

    @Test
    fun prefetchRequiresCompleteFinalPlaylistAndEnoughProximityAtCurrentRate() {
        assertTrue(canAdvanceTarget(12_000, 1f, false, false, 30_037, 30_037))
        assertTrue(canAdvanceTarget(29_999, 2.5f, false, false, 30_037, 30_037))
        assertFalse(canAdvanceTarget(12_001, 1f, false, false, 30_037, 30_037))
        assertFalse(canAdvanceTarget(0, 1f, false, false, 30_000, 30_000))
        assertFalse(canAdvanceTarget(3_000, 1f, true, false, 2_000, 2_000))
        assertFalse(canAdvanceTarget(3_000, 1f, false, true, 30_000, 30_000))
        assertFalse(canAdvanceTarget(3_000, 1f, false, false, 30_000, 29_999))
        assertFalse(canAdvanceTarget(3_000, 1f, false, false, -1, 0))
    }

    @Test
    fun hlsRangeIsHalfOpenAndCannotLeakAcrossTracksOrVersions() {
        assertNull(playback.resourceAt(book.position(29_999)))
        assertEquals(manifest, playback.resourceAt(book.position(59_999)))
        assertNull(playback.resourceAt(book.position(60_000)))
        assertNull(playback.resourceAt(book.position(35_000).copy(mediaVersionId = "other")))
        val legacy = playback.copy(resources = listOf(manifest.copy(windowEndMs = null)))
        assertNull(legacy.resourceAt(book.position(75_000)))
        val wrongTrack = playback.copy(resources = listOf(manifest.copy(trackId = second.trackId)))
        assertNull(wrongTrack.resourceAt(book.position(30_000)))
    }

    @Test
    fun queueOnlyAcceptsAContiguousWindowButAnExplicitSeekMayStartInsideIt() {
        val exact = playback.window(first, book.position(30_000), queued = true)
        assertEquals(30_000L, exact.origin)
        assertEquals(60_000L, exact.end)
        val inside = book.position(35_000)
        assertEquals(exact, playback.window(first, inside, queued = false))
        assertThrows(IllegalStateException::class.java) {
            playback.window(first, inside, queued = true)
        }
        val oversized = playback.copy(resources = listOf(manifest.copy(windowEndMs = 76_000)))
        assertThrows(IllegalStateException::class.java) {
            oversized.window(first, inside, queued = false)
        }
    }

    @Test
    fun mixedBooksNeverReuseTheWrongTrackOrAssumeEveryUrlIsPresent() {
        val direct =
            MediaResource("tracks", "/api/v1/media/two", second.trackId, "audio/mp4", 75_000)
        for (kind in listOf("tracks", "artifacts")) {
            val source = playback.copy(resources = listOf(direct.copy(kind = kind)))
            assertNull(source.resourceAt(book.position(0)))
            assertEquals(135_000L, source.window(second, book.position(75_000), true).end)
        }
    }

    @Test
    fun onlyPrefetchCanExtendShortTransportRetries() {
        assertEquals(450L, retryDelay(SocketException(), 0, false))
        assertNull(retryDelay(SocketException(), 1, false))
        assertEquals(1_500L, retryDelay(SocketException(), 1, true))
        assertEquals(3_000L, retryDelay(ApiFailure(502, "UNAVAILABLE"), 2, true))
        assertNull(retryDelay(SocketException(), 3, true))
        assertNull(retryDelay(SSLException("certificate"), 0, true))
        assertNull(retryDelay(ApiFailure(403, "DENIED"), 0, true))
        assertNull(retryDelay(ApiFailure(429, "QUOTA"), 0, true))
        assertNull(retryDelay(ApiFailure(429, "QUOTA", retryAfterSeconds = 2), 1, true))
        assertEquals(
            5_000L,
            retryDelay(ApiFailure(503, "UNAVAILABLE", retryAfterSeconds = 5), 1, true),
        )
    }

    @Test
    fun newTargetOptionsAreSentOnlyForCapableSessions() {
        val p = book.position(60_000)
        val legacy = canonicalBody(session.targetRequest(p, "old", true))
        assertEquals(setOf("position"), json.parseToJsonElement(legacy).jsonObject.keys)
        val current = session.copy(trackSelection = true)
        assertEquals(legacy, canonicalBody(current.targetRequest(p, null, false)))
        val conditional = canonicalBody(current.targetRequest(p, "old", true))
        assertTrue(conditional.contains("\"if_target_id\":\"old\""))
        assertTrue(conditional.contains("\"force_transcode\":true"))
    }
}
