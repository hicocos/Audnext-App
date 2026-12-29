package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Library
import com.audnext.reader.domain.Site
import com.audnext.reader.feature.BookSort
import com.audnext.reader.feature.LibraryScope
import com.audnext.reader.feature.ListeningFilter
import com.audnext.reader.feature.SearchScope
import com.audnext.reader.feature.discoverSelection
import org.junit.Assert.*
import org.junit.Test

class DiscoverTest {
    private val books = List(60) { Book("id-$it", "Book $it") }

    @Test
    fun noVisibleLibrariesHaveNoLabelOrSwitcher() {
        val scope = LibraryScope(emptyList(), "previous")
        assertNull(scope.name)
        assertFalse(scope.canSwitch)
    }

    @Test
    fun onlyVisibleLibraryIsNamedEvenWithAnAllOrStaleSelection() {
        val library = Library("only", "有声书")
        for (id in listOf(null, "only", "previous")) {
            val scope = LibraryScope(listOf(library), id)
            assertEquals(library.name, scope.name)
            assertFalse(scope.canSwitch)
        }
    }

    @Test
    fun multipleLibrariesKeepAllAndIndividualScopes() {
        val libraries = listOf(Library("a", "故事"), Library("b", "历史"))
        val all = LibraryScope(libraries, null)
        assertTrue(all.canSwitch)
        assertEquals("全部书库", all.name)
        val selected = LibraryScope(libraries, "b")
        assertTrue(selected.canSwitch)
        assertEquals("历史", selected.name)
        assertEquals(all.name, LibraryScope(libraries, "previous").name)
    }

    @Test
    fun recentSortIsAvailableForBrowsingAndSearchOnlyWhenAdvertised() {
        val old = json.decodeFromString<Site>("""{"name":"旧站"}""")
        val site = json.decodeFromString<Site>("""{"name":"新站","recent_item_sort":true}""")
        fun options(site: Site, searching: Boolean) =
            BookSort.available(searching, site.recentItemSort).map { it.query }

        assertEquals(listOf("title"), options(old, false))
        assertEquals(listOf("relevance", "title"), options(old, true))
        assertEquals(listOf("title", "recent"), options(site, false))
        assertEquals(listOf("relevance", "title", "recent"), options(site, true))
    }

    @Test
    fun searchFiltersOnlyByListeningProgress() {
        assertEquals(
            listOf("全部" to null, "未开始" to "not_started", "在听" to "in_progress", "已听完" to "completed"),
            ListeningFilter.entries.map { it.label to it.query },
        )
    }

    @Test
    fun searchOffersOnlyPeopleAndAddsLocalSearchForDownloads() {
        val online = SearchScope.available(hasLocal = false)
        assertEquals(listOf("书目", "作者", "演播者"), online.map { it.label })
        assertEquals(listOf("authors", "narrators"), online.mapNotNull { it.entityKind })
        assertEquals(online + SearchScope.Local, SearchScope.available(hasLocal = true))
    }

    @Test
    fun advancingThroughTheCarouselLeavesTheStripOutOfTheRotation() {
        val selection = discoverSelection(books.take(30), seed = 42)
        assertEquals(12, selection.suggested.size)
        assertTrue(selection.carousel.none { it in selection.suggested })
        assertEquals(books.take(30).toSet(), (selection.carousel + selection.suggested).toSet())
    }

    @Test
    fun loadingMoreBooksKeepsTheStripAndExistingCardsInOrder() {
        val first = discoverSelection(books.take(30), seed = 42)
        val next = discoverSelection(books.take(30) + books.drop(29), seed = 42)
        assertEquals(first.suggested, next.suggested)
        assertEquals(first.carousel, next.carousel.take(first.carousel.size))
        assertEquals(books.size, next.carousel.size + next.suggested.size)
    }

    @Test
    fun smallLibrariesKeepTheFirstCardSeparateAndAllowSwitchingWhenPossible() {
        for (size in 0..5) {
            val selection = discoverSelection(books.take(size), seed = 42)
            assertEquals(size > 1, selection.carousel.size > 1)
            assertEquals((size - 1).coerceIn(0, 3), selection.suggested.size)
            assertFalse(selection.suggested.contains(selection.carousel.firstOrNull()))
        }
    }
}
