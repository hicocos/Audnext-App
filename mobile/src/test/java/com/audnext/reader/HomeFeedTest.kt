package com.audnext.reader

import com.audnext.reader.data.ApiFailure
import com.audnext.reader.feature.HomeRead
import com.audnext.reader.feature.ReaderChanges
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class HomeFeedTest {
    private suspend fun CoroutineScope.finishReads() {
        coroutineContext.job.children.toList().joinAll()
    }

    @Test
    fun fastReturnSharesPendingAndFreshReadsButNeverMasksManualRefresh() = runBlocking {
        val clock = TestTimeSource()
        val read = HomeRead<Int>(this, clock)
        val first = CompletableDeferred<Int>()
        read.read("wifi") { first.await() }
        assertFalse(read.fresh)
        read.read("wifi") { error("A tab switch restarted an in-flight request") }
        first.complete(1)
        finishReads()
        assertEquals(1, read.data.value)
        assertTrue(read.fresh)
        clock += 29.seconds
        read.read("wifi") { error("A tab switch restarted a fresh request") }
        finishReads()
        assertNull(read.data.failure)
        clock += 1.seconds
        assertFalse(read.fresh)
        read.read("wifi") { 2 }
        finishReads()
        assertEquals(2, read.data.value)
        read.data.reload()
        assertFalse(read.fresh)
        read.read("wifi") { 3 }
        finishReads()
        assertEquals(3, read.data.value)
    }

    @Test
    fun changedSignalReplacesPendingWorkAndFailuresCanBeRetriedImmediately() = runBlocking {
        val read = HomeRead<String>(this)
        val started = CompletableDeferred<Unit>()
        read.read(0) {
            started.complete(Unit)
            awaitCancellation()
        }
        started.await()
        read.read(1) { "new" }
        finishReads()
        assertEquals("new", read.data.value)
        read.read(2) { throw IOException() }
        finishReads()
        assertNotNull(read.data.error)
        assertFalse(read.fresh)
        assertEquals("new", read.data.value)
        read.read(2) { throw ApiFailure(403, "DENIED") }
        finishReads()
        assertNull(read.data.value)
        read.read(2) { "restored" }
        finishReads()
        assertEquals("restored", read.data.value)
        assertFalse(read.data.busy)
    }

    @Test
    fun onlyAcceptedHomeResultsReachThePreviewCache() = runBlocking {
        val observed = mutableListOf<Int?>()
        val read = HomeRead<Int>(this) { observed += it.value }
        val first = CompletableDeferred<Int>()
        read.read(0) { first.await() }
        read.data.reload()
        first.complete(1)
        finishReads()
        assertTrue(observed.isEmpty())
        read.read(0) { 2 }
        finishReads()
        read.read(0) { error("Fresh data should not be written again") }
        read.read(1) { throw ApiFailure(404, "MISSING") }
        finishReads()
        assertEquals(listOf(2, null), observed)
    }

    @Test
    fun removingRecentBooksRefreshesCountsWithoutInvalidatingUnrelatedLists() {
        val changes = ReaderChanges()
        val overview = changes.homeSignal
        val listening = changes.listeningSignal
        changes.recent++
        assertNotEquals(overview, changes.homeSignal)
        assertEquals(listening, changes.listeningSignal)
    }
}
