package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.Page
import com.audnext.reader.feature.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class CatalogPagesTest {
    private val results = CatalogPages<Int>()

    private suspend fun read(
        refresh: Int = 0,
        fetch: suspend (String?, Boolean?) -> Page<Int>,
    ) = results.run(refresh, { it }, fetch)

    @Test
    fun browseAndSearchRestoreACompatibleUserChoiceWithoutOverwritingIt() {
        val old = json.decodeFromString<Preferences>("""{"list_view":true}""")
        val saved =
            json.decodeFromString<Preferences>(json.encodeToString(BookSort.Recent.save(old)))
        assertTrue(saved.listView)
        for (searching in listOf(true, false)) {
            val options = BookSort.available(searching, true)
            val fallback = if (searching) BookSort.Relevance else BookSort.Title
            assertEquals(fallback, BookSort.selected(options, old))
            assertEquals(fallback, BookSort.selected(options, old.copy(bookSort = "unknown")))
            assertEquals(fallback, BookSort.selected(BookSort.available(searching, false), saved))
            assertEquals(BookSort.Recent, BookSort.selected(options, saved))
            assertEquals(BookSort.Title, BookSort.selected(options, BookSort.Title.save(saved)))
        }
        val search = BookSort.Relevance.save(saved)
        assertEquals(BookSort.Relevance, BookSort.selected(BookSort.available(true, true), search))
        assertEquals(BookSort.Recent, BookSort.selected(BookSort.available(false, true), search))
        assertEquals(BookSort.Title, BookSort.selected(BookSort.available(false, true), old))
    }

    @Test
    fun nextAndPreviousReplaceOnePageAndReturningNeverConsumesACursor() = runBlocking {
        read { cursor, totals ->
            assertNull(cursor)
            assertEquals(true, totals)
            Page(listOf(1, 1, 2), "abc", 3, 1)
        }
        assertEquals(listOf(1, 2), results.items)
        assertFalse(results.canGoBack)
        assertEquals(3, results.total)
        read { _, _ -> error("no implicit load") }
        results.next()
        results.next()
        assertTrue(results.busy)
        assertFalse(results.refreshing)
        read { cursor, _ ->
            assertEquals("abc", cursor)
            assertEquals(1, results.number)
            assertEquals(listOf(1, 2), results.items)
            Page(listOf(3, 4), "def", 3, 2)
        }
        assertEquals(listOf(3, 4), results.items)
        assertEquals(2, results.number)
        results.next()
        read { cursor, _ ->
            assertEquals("def", cursor)
            Page(listOf(5), "abc")
        }
        assertEquals(3, results.number)
        assertNull(results.total)
        assertFalse(results.canGoForward)
        results.previous()
        read { cursor, _ ->
            assertEquals("abc", cursor)
            Page(listOf(3, 4), "def")
        }
        assertTrue(results.canGoForward)
        assertTrue(results.canGoBack)
        results.refresh()
        assertTrue(results.refreshing)
        read { cursor, _ ->
            assertEquals("abc", cursor)
            Page(listOf(6, 7), "updated")
        }
        assertEquals(listOf(6, 7), results.items)
        results.previous()
        read { cursor, _ ->
            assertNull(cursor)
            Page(listOf(1, 2), "abc")
        }
        assertEquals(1, results.number)
        assertFalse(results.canGoBack)
        assertNull(results.error)
    }

    @Test
    fun failedTurnPreservesThePageAndRetryButLossOfAccessClearsEverything() = runBlocking {
        read { _, _ -> Page(listOf(1), "token") }
        results.next()
        read { _, _ -> throw IOException("offline") }
        assertEquals(1, results.number)
        assertEquals(listOf(1), results.items)
        assertNotNull(results.error)
        results.retry()
        read { cursor, _ ->
            assertEquals("token", cursor)
            Page(listOf(2))
        }
        assertEquals(2, results.number)
        assertNull(results.error)
        read(1) { cursor, _ ->
            assertEquals("token", cursor)
            throw ApiFailure(403, "DENIED")
        }
        assertTrue(results.items.isEmpty())
        assertFalse(results.canGoBack)
        assertFalse(results.canGoForward)
        results.retry()
        read(1) { cursor, _ ->
            assertNull(cursor)
            Page(listOf(3))
        }
        assertEquals(listOf(3), results.items)
    }

    @Test
    fun staleBookAndEntityAnchorsRecoverOnceFromTheFirstPage() = runBlocking {
        read { _, _ -> Page(listOf(1), "bad") }
        repeat(2) { mode ->
            results.next()
            val cursors = mutableListOf<String?>()
            read { cursor, _ ->
                cursors += cursor
                if (cursor == null) Page(listOf(2), "bad")
                else if (mode == 0) throw ApiFailure(400, "STALE_CURSOR") else Page(emptyList())
            }
            assertEquals(listOf("bad", null), cursors)
            assertEquals(listOf(2), results.items)
            assertEquals(1, results.number)
        }
    }

    @Test
    fun oldServerCanRejectTotalCountsAndStillTurnPages() = runBlocking {
        val params = mutableListOf<Boolean?>()
        read { _, totals ->
            params += totals
            if (totals == true) throw ApiFailure(400, "INVALID")
            Page(listOf(1), "more")
        }
        results.next()
        read { _, totals ->
            params += totals
            Page(listOf(2))
        }
        assertEquals(listOf(true, null, null), params)
        assertEquals(2, results.number)
        assertFalse(results.canGoForward)
    }

    @Test
    fun pageTrailBelongsToOneQueryAndCancelledNavigationCanResume() = runBlocking {
        val slot = CatalogSlot<Int>()
        val keys = listOf("site", "library", "word", "completed", "recent")
        val page = slot.select(keys)
        page.run(1, { it }) { _, _ -> Page(listOf(1), "more") }
        page.next()
        val pending =
            launch(start = CoroutineStart.UNDISPATCHED) {
                page.run(1, { it }) { _, _ -> awaitCancellation() }
            }
        pending.cancelAndJoin()
        assertSame(page, slot.select(keys))
        page.run(1, { it }) { cursor, _ ->
            assertEquals("more", cursor)
            Page(listOf(2))
        }
        assertEquals(2, page.number)
        keys.indices.forEach { index ->
            val changed = slot.select(keys.toMutableList().apply { set(index, "new") })
            assertTrue(changed.items.isEmpty())
            assertFalse(changed.canGoBack)
            assertEquals(1, changed.number)
        }
    }

    @Test
    fun numberingIsOptInAndKeepsAllServerFiltersAndOpaqueCursor() = runBlocking {
        MockWebServer().use { server ->
            val api =
                endpoints<ReaderApi>(server.url("/").toString().removeSuffix("/"), OkHttpClient())
            repeat(3) {
                server.enqueue(
                    MockResponse()
                        .setBody(
                            """{"items":[],"next_cursor":"C","current_page":2,"total_pages":12}"""
                        )
                )
            }
            val token = "page+A/B=="
            val page =
                api.books(
                    "lib",
                    "潮 汐",
                    "recent",
                    listening = "in_progress",
                    cursor = token,
                    limit = CATALOG_PAGE_SIZE,
                    includeTotal = true,
                )
            assertEquals(2, page.currentPage)
            assertEquals(12, page.totalPages)
            val url = server.takeRequest().requestUrl!!
            val params =
                mapOf(
                    "q" to "潮 汐",
                    "sort" to "recent",
                    "library_id" to "lib",
                    "listening" to "in_progress",
                    "limit" to "24",
                    "cards" to "true",
                    "cursor" to token,
                    "include_total" to "true",
                )
            assertEquals(params, url.queryParameterNames.associateWith { url.queryParameter(it) })
            api.entities("authors", "海", "lib", token, CATALOG_PAGE_SIZE, true)
            val entities = server.takeRequest().requestUrl!!
            assertEquals("authors", entities.queryParameter("kind"))
            assertEquals(token, entities.queryParameter("cursor"))
            assertEquals("true", entities.queryParameter("include_total"))
            api.books()
            assertNull(server.takeRequest().requestUrl!!.queryParameter("include_total"))
        }
    }
}
