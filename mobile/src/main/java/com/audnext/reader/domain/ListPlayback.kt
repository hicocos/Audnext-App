package com.audnext.reader.domain

internal val Track.displayTitle: String
    get() = label?.takeIf { it.isNotBlank() } ?: "第 $ordinal 集"

private val episodeRange = Regex("""(\d+)\s*[-~至–]\s*(\d+)""")

internal fun episodeMatches(tracks: List<Track>, query: String): List<Track> {
    val text = query.trim()
    if (text.isEmpty()) return tracks
    val range = episodeRange.matchEntire(text)
    if (range != null) {
        val start = range.groupValues[1].toIntOrNull() ?: return emptyList()
        val end = range.groupValues[2].toIntOrNull() ?: return emptyList()
        return tracks.filter { it.ordinal in start..end }
    }
    val number = text.toIntOrNull()
    return tracks.filter {
        if (number != null) it.ordinal == number else it.label?.contains(text, true) == true
    }
}

/** Preserve the stored key when the server remaps unchanged audio after a rescan. */
internal fun offlineListEntry(book: Book, key: String, current: String): Entry? {
    val saved = listMember(key)
    val local = listMember(current)
    if (book.itemId != saved.itemId || local.itemId != saved.itemId) return null
    val preview = Preview(book.durationMs, book.cover?.url)
    if (saved.trackId == null) return Entry(book.itemId, book.title, preview)
    val timeline = book.timeline ?: return null
    val track = timeline.tracks.firstOrNull { it.trackId == local.trackId } ?: return null
    return Entry(
        book.itemId,
        book.title,
        preview.copy(durationMs = track.durationMs),
        track = track,
        sourceTrackId = saved.trackId,
        mediaVersionId = timeline.mediaVersionId,
    )
}

data class ListRun(val id: String, val name: String, val keys: List<String>)

internal fun BookList.nextEntry(key: String): Entry? {
    val at = items.indexOfFirst { it.listKey == key }
    if (at < 0) return null
    return items.asSequence().drop(at + 1).firstOrNull(Entry::playable)
}

// Chapter controls follow only adjacent selected tracks. Book transitions
// always re-read the collection to see changes made on another device.
internal fun BookList.audioRun(key: String): FavoriteOrder? {
    val at = items.indexOfFirst { it.listKey == key }
    if (at < 0 || items[at].track == null || !items[at].playable) return null
    var start = at
    while (start > 0 && items[start - 1].track != null) start--
    val rows =
        items
            .asSequence()
            .drop(start)
            .takeWhile { it.track != null }
            .filter(Entry::playable)
            .toList()
    val audio = rows.map {
        FavoriteAudio(
            it.itemId,
            it.title,
            requireNotNull(it.mediaVersionId),
            requireNotNull(it.track),
        )
    }
    return FavoriteOrder(
        audio,
        rows.indexOfFirst { it.listKey == key },
        ListRun(collectionId, label, rows.map(Entry::listKey)),
    )
}

internal fun BookList.missing(keys: List<String>): List<String> {
    val present = hashSetOf<String>()
    for (row in items) {
        present += row.listKey
        present += row.currentKey
    }
    return keys.filter { present.add(it) }
}

internal fun episodeSelection(tracks: List<Track>): String {
    if (tracks.isEmpty()) return "整本专辑"
    val ranges = mutableListOf<String>()
    var start = tracks.first().ordinal
    var last = start
    fun add() {
        ranges += if (start == last) start.toString() else "$start–$last"
    }
    for (track in tracks.drop(1)) {
        if (track.ordinal != last + 1) {
            add()
            start = track.ordinal
        }
        last = track.ordinal
    }
    add()
    return "第 ${ranges.joinToString("、")} 集"
}

// Whole books keep their own slots. Group selected tracks using the first
// occurrence of the album, including additions made after the initial pick.
internal fun List<Entry>.inAlbumOrder(): List<Entry> = groupBy {
    it.itemId to (it.track != null)
}
    .values
    .flatMap { rows ->
        rows.sortedBy { it.track?.ordinal }
    }

internal fun List<Entry>.albumRange(index: Int): IntRange {
    val row = this[index]
    if (row.track == null) return index..index
    var first = index
    var last = index
    fun same(i: Int) = getOrNull(i)?.let { it.track != null && it.itemId == row.itemId } == true
    while (same(first - 1)) first--
    while (same(last + 1)) last++
    return first..last
}

internal fun MutableList<Entry>.moveAlbum(from: Int, to: Int): Boolean {
    if (from !in indices || to !in indices || from == to) return false
    val group = albumRange(from)
    if (to in group) return false
    val target = albumRange(to)
    val moving = subList(group.first, group.last + 1).toList()
    subList(group.first, group.last + 1).clear()
    addAll(if (from < to) target.last + 1 - moving.size else target.first, moving)
    return true
}
