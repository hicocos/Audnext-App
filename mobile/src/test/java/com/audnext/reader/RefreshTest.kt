package com.audnext.reader

import com.audnext.reader.data.ApiFailure
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Page
import com.audnext.reader.feature.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

class RefreshTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rotationSharesAnOutstandingReadWhileRetryRefreshAndNewBooksReplaceIt() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val slot = LoadSlot<String>()
            val keys = listOf("reader", "book")
            val data = slot.select(keys)
            val response = CompletableDeferred<String>()
            val jobs = mutableListOf<Job>()
            val load: suspend () -> String = {
                jobs += currentCoroutineContext().job
                response.await()
            }
            slot.start(data, 1, load)
            slot.start(slot.select(keys), 1, load)
            assertEquals(1, jobs.size)
            assertTrue(jobs.single().isActive)

            data.reload()
            slot.start(data, 1, load)
            assertTrue(jobs[0].isCancelled)
            slot.start(data, 2, load)
            assertTrue(jobs[1].isCancelled)
            val next = slot.select(listOf("reader", "other"))
            assertTrue(jobs[2].isCancelled)
            slot.start(data, 2, load)
            assertEquals(3, jobs.size)
            slot.start(next, 2, load)
            response.complete("new")
            assertNull(data.value)
            assertEquals("new", next.value)
            assertFalse(next.busy)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun sameResourceKeepsContentAndDenialRemovesIt() = runBlocking {
        val slot = LoadSlot<String>()
        val data = slot.select(listOf("reader", "book"))
        data.run { "first" }
        assertSame(data, slot.select(listOf("reader", "book")))
        data.reload()
        data.run {
            assertTrue(data.busy)
            assertEquals("first", data.value)
            throw IOException()
        }
        assertNotNull(data.error)
        assertEquals("first", data.value)
        data.run { "updated" }
        assertNull(data.error)
        assertEquals("updated", data.value)
        data.run { throw ApiFailure(403, "DENIED") }
        assertNull(data.value)
        assertNotSame(data, slot.select(listOf("reader", "other-book")))
        assertNotSame(data, slot.select(listOf("other-reader", "book")))
    }

    @Test
    fun staleReadCannotUndoNewerResponseOrWrite() = runBlocking {
        val data = Load<Int>()
        val release = CompletableDeferred<Unit>()
        val stale =
            launch(start = CoroutineStart.UNDISPATCHED) {
                data.run {
                    release.await()
                    1
                }
            }
        data.run { 2 }
        release.complete(Unit)
        stale.join()
        assertEquals(2, data.value)
        data.run {
            data.replace(4)
            3
        }
        assertEquals(4, data.value)
    }

    @Test
    fun failedRefreshKeepsEveryPageAndRetryStartsFromTheBeginning() = runBlocking {
        val pages = Pager<Int>()
        pages.run(0, { it }) { Page(listOf(1, 2), "next") }
        pages.more()
        pages.run(0, { it }) { Page(listOf(2, 3, 4), "tail") }
        pages.run(1, { it }) { after ->
            if (after == null) Page(listOf(5, 1), "new-next")
            else {
                assertEquals("new-next", after)
                assertEquals(listOf(1, 2, 3, 4), pages.items)
                throw IOException()
            }
        }
        assertNotNull(pages.error)
        assertEquals(listOf(1, 2, 3, 4), pages.items)
        assertEquals("tail", pages.cursor)
        pages.more()
        pages.run(1, { it }) { after ->
            if (after == null) Page(listOf(5, 1), "new-next") else Page(listOf(1, 3, 4))
        }
        assertEquals(listOf(5, 1, 3, 4), pages.items)
        assertNull(pages.error)
        pages.run(2, { it }) { throw ApiFailure(404, "GONE") }
        assertTrue(pages.items.isEmpty())
        assertNull(pages.cursor)
    }

    @Test
    fun cancelledRefreshResumesAndReturningToFinishedListDoesNotLoadMore() = runBlocking {
        val pages = Pager<Int>()
        pages.run(0, { it }) { Page(listOf(1), "next") }
        val request =
            launch(start = CoroutineStart.UNDISPATCHED) {
                pages.run(1, { it }) { awaitCancellation() }
            }
        request.cancelAndJoin()
        assertEquals(listOf(1), pages.items)
        pages.run(1, { it }) { after ->
            assertNull(after)
            Page(listOf(2), "more")
        }
        assertEquals(listOf(2), pages.items)
        pages.run(1, { it }) { error("Returning must not consume a cursor") }
        assertNull(pages.error)
        assertFalse(pages.busy)
    }

    @Test
    fun overlappingPagesCannotOverwriteTheNewerRefresh() = runBlocking {
        val slot = PagerSlot<Int>()
        val pages = slot.select(listOf("account", "filter"))
        val release = CompletableDeferred<Unit>()
        val earlier =
            launch(start = CoroutineStart.UNDISPATCHED) {
                pages.run(0, { it }) {
                    release.await()
                    Page(listOf(3))
                }
            }
        pages.run(1, { it }) { Page(listOf(4)) }
        release.complete(Unit)
        earlier.join()
        assertEquals(listOf(4), pages.items)
        assertSame(pages, slot.select(listOf("account", "filter")))
        assertTrue(slot.select(listOf("account", "new-filter")).items.isEmpty())
        assertTrue(slot.select(listOf("other", "filter")).items.isEmpty())
    }

    @Test
    fun favoriteIsImmediateDeduplicatedAndIsolated() = runBlocking {
        val changes = ReaderChanges()
        val book = Book("a", "A")
        val release = CompletableDeferred<Unit>()
        val request =
            launch(start = CoroutineStart.UNDISPATCHED) {
                changes.toggle(book) {
                    assertTrue(it)
                    release.await()
                }
            }
        assertTrue(changes.favorite(book))
        changes.toggle(book) { fail("second click") }
        assertEquals(0, changes.favorites)
        changes.reconcile(book, 0)
        assertTrue(changes.favorite(book))
        release.complete(Unit)
        request.join()
        assertEquals(1, changes.favorites)
        assertEquals(0, changes.listening)
        assertEquals(0, changes.lists)
        changes.reconcile(book, 0)
        assertTrue(changes.favorite(book))
        changes.reconcile(book, 1)
        assertFalse(changes.favorite(book))
        changes.listChanged("queue")
        assertEquals(0, changes.listVersion("books"))
        assertEquals(1, changes.listVersion("queue"))
        assertEquals(1, changes.favorites)
    }

    @Test
    fun favoriteFailureAndCancellationRollBack() = runBlocking {
        val changes = ReaderChanges()
        val book = Book("a", "A", favorite = true)
        val result = runCatching {
            changes.toggle(book) {
                assertFalse(changes.favorite(book))
                throw IOException()
            }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(changes.favorite(book))
        val pending =
            launch(start = CoroutineStart.UNDISPATCHED) {
                changes.toggle(book) { awaitCancellation() }
            }
        pending.cancelAndJoin()
        assertTrue(changes.favorite(book))
        assertEquals(0, changes.favorites)
        changes.toggle(book) {}
        assertFalse(changes.favorite(book))
        assertEquals(1, changes.favorites)
    }
}
