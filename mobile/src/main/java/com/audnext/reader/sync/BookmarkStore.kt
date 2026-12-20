package com.audnext.reader.sync

import androidx.room.withTransaction
import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

/**
 * A desired note, the last acknowledged note and an immutable in-flight mutation may differ. Keeping all three lets
 * someone continue editing offline after a response is lost.
 */
@Singleton
class BookmarkStore @Inject constructor(private val db: ReaderDb, private val dao: ReaderDao) {
    private val network = Mutex()

    suspend fun add(owner: String, book: Book, at: Long, note: String? = null) {
        val timeline = requireNotNull(book.timeline)
        val position = timeline.position(at)
        val text =
            note?.trim()?.takeIf { it.isNotBlank() }
                ?: "${timeline.chapter(position.bookMs).title} · ${clock(position.bookMs)}"
        val noteText = text.take(2048)
        val mark =
            SavedMark(
                owner,
                book.itemId,
                newId(),
                json.encodeToString(position),
                position.bookMs,
                noteText,
                bookTitle = book.title,
                chapterTitle = timeline.chapter(position.bookMs).title,
            )
        dao.put(mark)
    }

    suspend fun change(mark: SavedMark, note: String?) {
        db.withTransaction {
            val latest = dao.mark(mark.owner, mark.bookId, mark.id) ?: error("书签已经删除")
            check(latest.note == mark.note) { "这枚书签已修改，请重新打开" }
            require(note == null || (note.isNotBlank() && note.length <= 2048))
            val next =
                latest.copy(
                    note = note,
                    updatedAt = System.currentTimeMillis(),
                )
            if (note == null && latest.operationId == null && latest.remoteId == null) dao.remove(latest)
            else dao.put(next)
        }
    }

    private suspend fun snapshot(connection: Connection, book: String): Map<String, Bookmark> {
        val result = linkedMapOf<String, Bookmark>()
        var after: String? = null
        do {
            val page = connection.reader.bookmarks(book, after)
            page.items.forEach { result[it.bookmarkId] = it }
            if (page.nextCursor == after) break
            after = page.nextCursor
        } while (after != null)
        return result
    }

    private fun local(owner: String, book: String, mark: Bookmark, id: String = mark.bookmarkId) =
        SavedMark(
            owner,
            book,
            id,
            json.encodeToString(mark.position),
            mark.position.bookMs,
            mark.note,
            remoteId = mark.bookmarkId,
            revision = mark.revision,
            remoteNote = mark.note,
        )

    suspend fun refresh(connection: Connection, source: Book) = network.withLock {
        val owner = connection.id
        val book = source.itemId
        fun indexed(mark: SavedMark): SavedMark {
            val title =
                source.timeline
                    ?.takeIf { it.mediaVersionId == mark.position().mediaVersionId }
                    ?.chapter(mark.bookMs)
                    ?.title
            return mark.copy(bookTitle = source.title, chapterTitle = title ?: mark.chapterTitle)
        }
        val remote = snapshot(connection, book)
        db.withTransaction {
            val existing = dao.listMarks(owner, book)
            val claimed = existing.mapNotNull { it.remoteId }.toSet()
            val uncertain = existing.any { it.remoteId == null && it.operationId != null }
            for (mark in existing) {
                if (mark.dirty()) continue
                val current = remote[mark.remoteId]
                when {
                    current == null -> dao.remove(mark)
                    current.revision != mark.revision -> dao.put(indexed(local(owner, book, current, mark.id)))
                    mark.bookTitle != source.title || mark.chapterTitle == null -> {
                        val updated = indexed(mark)
                        if (updated != mark) dao.put(updated)
                    }
                }
            }
            // Don't import a second copy of an unacknowledged creation.
            if (!uncertain)
                remote.values
                    .filter { it.bookmarkId !in claimed }
                    .forEach {
                        dao.put(indexed(local(owner, book, it)))
                    }
        }
    }

    private suspend fun next(mark: SavedMark): SavedMark? = db.withTransaction {
        val current = dao.mark(mark.owner, mark.bookId, mark.id) ?: return@withTransaction null
        if (!current.dirty() || current.error != null) return@withTransaction null
        if (current.operationId != null) return@withTransaction current
        current.copy(operationId = newId(), sentNote = current.note).also { dao.put(it) }
    }

    suspend fun upload(connection: Connection) = network.withLock {
        val api = connection.reader
        for (mark in dao.pendingMarks(connection.id)) {
            var work = next(mark)
            while (work != null) {
                val current = work
                val key = requireNotNull(current.operationId)
                val id = current.remoteId
                val text = current.sentNote
                val book = current.bookId
                val acknowledged =
                    try {
                        when {
                            id == null -> api.bookmark(book, MarkRequest(requireNotNull(text), current.position()), key)
                            text != null ->
                                api.updateMark(book, id, MarkRequest(text, expectedRevision = current.revision), key)
                            else -> {
                                api.deleteMark(book, id, current.revision, key)
                                null
                            }
                        }
                    } catch (e: ApiFailure) {
                        if (e.temporary || e.status == 401) throw e
                        if (id != null && text == null && e.status == 404) {
                            // A removed bookmark and a hidden book can both return 404.
                            api.book(book)
                            null
                        } else {
                            db.withTransaction {
                                val item = dao.mark(connection.id, book, current.id) ?: return@withTransaction
                                dao.put(item.copy(error = e.code, sentNote = null, operationId = null))
                            }
                            break
                        }
                    }
                db.withTransaction {
                    val latest = dao.mark(connection.id, book, current.id) ?: return@withTransaction
                    check(latest.operationId == key)
                    if (acknowledged == null) dao.remove(latest)
                    else
                        dao.put(
                            local(connection.id, book, acknowledged, current.id)
                                .copy(
                                    note = if (latest.note == text) acknowledged.note else latest.note,
                                    chapterTitle = latest.chapterTitle,
                                    bookTitle = latest.bookTitle,
                                )
                        )
                }
                work = next(current)
            }
        }
    }

    data class Comparison(val remote: Bookmark?)

    enum class Choice {
        LOCAL,
        SERVER,
        BOTH,
    }

    suspend fun compare(connection: Connection, mark: SavedMark): Comparison = network.withLock {
        require(connection.id == mark.owner)
        Comparison(snapshot(connection, mark.bookId)[mark.remoteId])
    }

    /** Apply only the pair the reader saw. A concurrent third edit needs a fresh choice. */
    suspend fun resolve(
        connection: Connection,
        mark: SavedMark,
        shown: Comparison,
        choice: Choice,
    ) = network.withLock {
        require(connection.id == mark.owner)
        val remote = snapshot(connection, mark.bookId)[mark.remoteId]
        check(remote == shown.remote) { "其他设备刚修改了书签，请重新对照" }
        db.withTransaction {
            val current = dao.mark(connection.id, mark.bookId, mark.id) ?: return@withTransaction
            check(current.error != null && current == mark) { "本机书签已变化，请重新对照" }
            if (choice == Choice.BOTH) {
                require(remote != null && !current.note.isNullOrBlank())
                dao.put(
                    SavedMark(
                        current.owner,
                        current.bookId,
                        newId(),
                        current.positionData,
                        current.bookMs,
                        current.note,
                        bookTitle = current.bookTitle,
                        chapterTitle = current.chapterTitle,
                    )
                )
            }
            when {
                remote == null && (choice != Choice.LOCAL || current.note == null) -> dao.remove(current)
                remote == null -> dao.put(current.copy(remoteId = null, remoteNote = null, revision = 0, error = null))
                else ->
                    dao.put(
                        local(connection.id, mark.bookId, remote, mark.id)
                            .copy(
                                note = if (choice == Choice.LOCAL) current.note else remote.note,
                                bookTitle = current.bookTitle,
                                chapterTitle = current.chapterTitle,
                            )
                    )
            }
        }
    }
}
