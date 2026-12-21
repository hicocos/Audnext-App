package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.newId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class SkipSettingsTest {
    @Test
    fun endpointsUseAlbumPathRevisionAndStableRetryKey() {
        val item = newId()
        val key = newId()
        val reset = SkipChange(4, 0, 0)
        MockWebServer().use { server ->
            val api =
                endpoints<ReaderApi>(server.url("/").toString().removeSuffix("/"), OkHttpClient())
            server.enqueue(
                MockResponse()
                    .setBody(
                        """{"item_id":"$item","revision":4,"intro_seconds":22,"outro_seconds":180}"""
                    )
            )
            val prior = runBlocking { api.skipSettings(item) }
            assertEquals(SkipSettings(22, 180, 4), prior.checked(item))
            val get = server.takeRequest()
            assertEquals("/api/v1/items/$item/skip-settings", get.path)
            assertEquals("GET", get.method)
            repeat(2) {
                server.enqueue(
                    MockResponse()
                        .setBody(
                            """{"item_id":"$item","revision":5,"intro_seconds":0,"outro_seconds":0}"""
                        )
                )
                val result = runBlocking { api.setSkipSettings(item, reset, key) }
                assertEquals(SkipSettings(revision = 5), result.checked(item))
                val put = server.takeRequest()
                assertEquals(get.path, put.path)
                assertEquals("PUT", put.method)
                assertEquals(key, put.getHeader("Idempotency-Key"))
                assertEquals(
                    """{"expected_revision":4,"intro_seconds":0,"outro_seconds":0}""",
                    put.body.readUtf8(),
                )
            }
        }
    }

    @Test
    fun rejectWrongItemOrInvalidValues() {
        val value = SkipRecord("one", 0, 0, 0)
        assertThrows(IllegalStateException::class.java) { value.checked("two") }
        assertThrows(IllegalStateException::class.java) {
            value.copy(introSeconds = -1).checked("one")
        }
        assertThrows(IllegalStateException::class.java) {
            value.copy(outroSeconds = 181).checked("one")
        }
        assertThrows(IllegalStateException::class.java) { value.copy(revision = -1).checked("one") }
    }

    @Test
    fun offlineClearRetainsItsRevisionAndKeyAcrossRestarts() {
        val other = SkipSettings(180, 3, 1)
        val pending = SkipSettings(revision = 7, pendingKey = newId())
        val initial = Preferences().withSkip("two", other).withSkip("one", pending)
        val stored = json.decodeFromString<Preferences>(json.encodeToString(initial))
        assertEquals(pending, stored.skip["one"])
        assertEquals(other, stored.skip["two"])
        val saved = stored.withSkip("one", SkipSettings(revision = 8))
        assertEquals(8L, saved.skip["one"]?.revision)
        assertNull(saved.skip["one"]?.pendingKey)
        assertEquals(other, saved.skip["two"])
        assertTrue(Preferences().withSkip("two", SkipSettings()).skip.isEmpty())
    }
}
