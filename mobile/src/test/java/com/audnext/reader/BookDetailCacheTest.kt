package com.audnext.reader

import com.audnext.reader.data.BookDetailCache
import com.audnext.reader.domain.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookDetailCacheTest {
    @get:Rule val files = TemporaryFolder()
    private var now = 1_000_000_000L

    private fun cache(owner: String = "reader") = BookDetailCache(files.root, owner) { now }

    private fun entries() = files.root.walk().filter { it.extension == "json" }.toList()

    private val book =
        Book(
            "a",
            "远山",
            libraryId = "library",
            mediaVersionId = "v1",
            cover = Cover("/api/v1/media/v1/covers/image"),
            description = "这是一段简介。",
            authors = listOf(Person("author", "林溪")),
            narrators = listOf(Person("narrator", "云舟")),
            series = listOf(Person("series", "山海")),
            tags = listOf("游记"),
            timeline = Timeline("v1", 100, listOf(Track("t1", 0, 100, "山路"))),
        )

    @Test
    fun memoryAndRestartRestoreTheDirectoryButNeverGrantsFavoritesOrProgress() = runBlocking {
        val active = cache()
        val write =
            active.save(
                book.copy(
                    permissions = Permissions(play = true, download = true),
                    favorite = true,
                    card = Card(progressMs = 90, completed = true, favorite = true),
                    playbackProblem = "旧状态",
                )
            )
        assertEquals(book, active.peek("a"))
        write.join()
        val saved = entries().single().readText()
        for (field in
            listOf("permissions", "favorite", "progress_ms", "completed", "旧状态")) assertFalse(
            saved.contains(field)
        )
        val restored = cache()
        assertNull(restored.peek("a"))
        assertEquals(book, restored.restore("a"))
        assertEquals("山路", restored.peek("a")?.timeline?.sections?.single()?.title)
        assertNull(cache("other").restore("a"))
        assertNull(restored.restore("other"))
    }

    @Test
    fun aRefreshReplacesBothCopiesAndAnAccessDenialRemovesBoth() = runBlocking {
        val active = cache()
        val edited = book.copy(title = "新书名", description = "新简介")
        active.save(book)
        active.save(edited).join()
        assertEquals(edited, active.peek("a"))
        assertEquals(edited, cache().restore("a"))
        active.save(book)
        val removed = active.remove("a")
        assertNull(active.peek("a"))
        removed.join()
        assertNull(cache().restore("a"))
    }

    @Test
    fun aLateDiskReadCannotOverwriteARefreshOrResurrectARemovedBook() = runBlocking {
        for (remove in listOf(false, true)) {
            cache().save(book).join()
            val reading = CompletableDeferred<Unit>()
            val finish = CountDownLatch(1)
            val current =
                BookDetailCache(files.root, "reader") {
                    // Pause only the first clock check, after decoding and before publication.
                    if (reading.complete(Unit)) finish.await(5, TimeUnit.SECONDS)
                    now
                }
            val result = async { current.restore("a") }
            withTimeout(5_000) { reading.await() }
            val fresh = book.copy(title = "最新")
            val write = if (remove) current.remove("a") else current.save(fresh)
            finish.countDown()
            val expected = if (remove) null else fresh
            assertEquals(expected, result.await())
            assertEquals(expected, current.peek("a"))
            write.join()
            assertEquals(expected, cache().restore("a"))
        }
    }

    @Test
    fun expiredFutureCorruptOrMisdirectedFilesAreMisses() = runBlocking {
        val active = cache()
        active.save(book).join()
        now += 12.hours.inWholeMilliseconds
        assertNull(active.peek("a"))
        assertNull(active.restore("a"))
        active.save(book).join()
        now--
        assertNull(active.restore("a"))
        active.save(book).join()
        entries().single().writeText("{")
        assertNull(cache().restore("a"))
        active.save(book).join()
        val file = entries().single()
        file.writeText(file.readText().replace("\"item_id\":\"a\"", "\"item_id\":\"b\""))
        assertNull(cache().restore("a"))
        assertTrue(entries().isEmpty())
    }

    @Test
    fun evictionBoundsBothCachesAndSignOutCannotBeUndoneByLateWrites() = runBlocking {
        val active = cache()
        for (i in 0 until 28) active.save(book.copy(itemId = "item$i")).join()
        assertEquals(24, entries().size)
        assertNull(active.peek("item23"))
        assertNotNull(active.peek("item24"))
        assertNotNull(active.peek("item27"))
        assertNotNull(active.restore("item23"))
        repeat(6) { active.save(book.copy(itemId = "later$it")) }
        active.close()
        active.save(book).join()
        assertNull(active.peek("a"))
        assertNull(cache().restore("a"))
        assertTrue(entries().isEmpty())
    }

    @Test
    fun aLargeDirectoryCanLiveOnDiskWithoutDisplacingSmallerBooksFromMemory() = runBlocking {
        val active = cache()
        active.save(book).join()
        val tracks = List(16_001) { Track("track$it", it * 100L, 100) }
        val large = book.copy(itemId = "large", timeline = Timeline("v1", 1_600_100L, tracks))
        active.save(large).join()
        assertNull(active.peek("large"))
        assertEquals(book, active.peek("a"))
        assertEquals(large, active.restore("large"))
        assertEquals(book, active.peek("a"))
    }

    @Test
    fun deletionOnOneAccountDoesNotTouchOtherAccounts() = runBlocking {
        cache().save(book).join()
        cache("other").save(book.copy(title = "另一位读者")).join()
        BookDetailCache.clear(files.root, "reader")
        assertNull(cache().restore("a"))
        assertEquals("另一位读者", cache("other").restore("a")?.title)
    }
}
