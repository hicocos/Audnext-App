package com.audnext.reader

import com.audnext.reader.core.*
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.sync.verify
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test
    fun roundTripShareKeepsOnlyPositionAndVersion() {
        val url = BookLink("https://books.example.org:8443", newId(), 75_000, newId())
        assertEquals(url, BookLink.parse(url.address()))
        assertNull(BookLink.parse(url.address().replace("/app/", "/app/?other")))
        assertNull(BookLink.parse(url.address().replace("https://", "http://")))
        assertNull(url.position(Timeline("different", 90_000, emptyList())))
    }

    @Test
    fun stationAndPlaybackOriginsAreDistinct() {
        assertEquals("https://example.org:8444", normalizeOrigin("example.org:8444/"))
        for (bad in
            listOf("http://example.org", "https://a@b", "https://example.org/api/v1", "https://example.org?x=1")) {
            assertThrows(Exception::class.java) { normalizeOrigin(bad) }
        }
        assertEquals("https://example.org/api/v1/media/file", resourceUrl("https://example.org", "/api/v1/media/file"))
        assertThrows(Exception::class.java) { resourceUrl("https://example.org", "//other.example.org/media") }
    }

    @Test
    fun nativeSessionPayloadHasOnlyAvailableFields() {
        val body = CreateSession("device", "book", capabilities = PlaybackMode.HLS.capabilities())
        val raw = canonicalBody(body)
        assertEquals(
            """{"capabilities":{"formats":[],"hls":true},"device_id":"device","item_id":"book","preference":"auto"}""",
            raw,
        )
        assertEquals(body, json.decodeFromString<CreateSession>(raw))
    }

    @Test
    fun serverReceiptMustMatchEntireSubmittedBatch() {
        val pt = Position("media", "track", 150, 150)
        val event =
            ListenEvent(
                "event",
                "device",
                "session",
                4,
                "book",
                "media",
                pt,
                "2026-12-19T00:00:00Z",
                "pause",
            )
        val batch = Batch("id", "branch", 8, listOf(event))
        val raw = canonicalBody(batch)
        assertFalse(raw.contains("interval_start"))
        assertFalse(raw.contains("listened_ms"))
        val receipt = BatchReceipt("id", "branch", raw.digest(), 8, true, 4, listOf("event"), "applied", 9)
        batch.verify(receipt, raw)
        assertEquals(receipt, json.decodeFromString<BatchReceipt>(json.encodeToString(receipt)))
        listOf(
                receipt.copy(durable = false),
                receipt.copy(branchId = "other"),
                receipt.copy(acceptedThroughSequence = 5),
                receipt.copy(eventIds = emptyList()),
                receipt.copy(requestSha256 = "bad"),
                receipt.copy(nextBaseRevision = null),
            )
            .forEach { changed ->
                assertThrows(IllegalStateException::class.java) { batch.verify(changed, raw) }
            }
    }

    @Test
    fun conflictsDoNotAdvanceBranchUntilResolved() {
        val point = Position("m", "t", 90, 90)
        val event =
            ListenEvent(
                "e",
                "d",
                "s",
                1,
                "b",
                "m",
                point,
                "2026-12-19T00:00:01Z",
                "listen",
                point.copy(bookMs = 0, trackMs = 0),
                45,
            )
        val batch = Batch("id", "branch", 8, listOf(event))
        val text = canonicalBody(batch)
        val conflict =
            BatchReceipt(
                "id",
                "branch",
                text.digest(),
                8,
                true,
                1,
                listOf("e"),
                "conflict_pending",
                conflictId = "c",
            )
        batch.verify(conflict, text)
        assertThrows(IllegalStateException::class.java) { batch.verify(conflict.copy(conflictId = null), text) }
        assertTrue(text.contains("\"listened_ms\":45"))
    }
}
