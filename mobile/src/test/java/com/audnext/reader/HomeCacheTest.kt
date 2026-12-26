package com.audnext.reader

import com.audnext.reader.data.HomeCache
import com.audnext.reader.domain.*
import kotlin.time.Duration.Companion.hours
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeCacheTest {
    @get:Rule val files = TemporaryFolder()
    private var now = 1_000_000_000L

    private fun cache(owner: String = "reader") = HomeCache(files.root, owner) { now }

    private val book =
        Book(
            "id",
            "星港",
            libraryId = "lib",
            mediaVersionId = "version",
            cover = Cover("/api/v1/media/version/covers/main"),
            authors = listOf(Person("author", "清川")),
        )
    private val home = LibraryHome(Counts(277, 17, 0), listOf(book), emptyList())

    @Test
    fun processRestartRestoresOnlyTheMatchingAccountAndLibrary() {
        cache().save(null, home)
        assertNull(cache("other").read(null))
        assertNull(cache().read("lib"))
        cache().save("lib", home.copy(counts = Counts(50, 1, 2)))
        assertEquals(home.counts, cache().read(null)?.counts)
        assertEquals(listOf(book), cache().read(null)?.recentlyAdded)
        assertEquals(50, cache().read("lib")?.counts?.readableItems)
        cache().save(null, home.copy(recentlyAdded = emptyList()))
        assertTrue(cache().read(null)!!.recentlyAdded.isEmpty())
    }

    @Test
    fun previewCannotSupplyPermissionsOrListeningHistory() {
        val detail =
            book.copy(
                card = Card(favorite = true, progressMs = 22_000),
                permissions = Permissions(play = true, download = true),
                timeline = Timeline("version", 100, emptyList()),
                description = "not a preview",
            )
        cache()
            .save("lib", home.copy(recentlyAdded = listOf(detail), continueSeries = listOf(detail)))
        assertEquals(book, cache().read("lib")?.recentlyAdded?.single())
        val saved = files.root.walk().single { it.isFile }.readText()
        assertFalse(saved.contains("not a preview"))
        assertFalse(saved.contains("progress_ms"))
    }

    @Test
    fun expiryClockRollbacksAndBrokenCacheAreMisses() {
        val cache = cache()
        cache.save(null, home)
        now += 12.hours.inWholeMilliseconds
        assertNull(cache.read(null))
        cache.save(null, home)
        now--
        assertNull(cache.read(null))
        cache.save(null, home)
        files.root.walk().single { it.isFile }.writeText("{")
        assertNull(cache.read(null))
        cache.save(null, home)
        assertEquals(home.counts, cache.read(null)?.counts)
    }

    @Test
    fun cacheIsBoundedAndClosedSessionsCannotRepopulateAfterSignOut() {
        val active = cache()
        repeat(10) { active.save("library-$it", home) }
        assertTrue(files.root.walk().count { it.isFile } <= 6)
        assertNotNull(active.read("library-9"))
        active.clear()
        assertNull(cache().read("library-9"))
        active.save(null, home)
        active.close()
        active.save(null, home)
        assertNull(cache().read(null))
    }
}
