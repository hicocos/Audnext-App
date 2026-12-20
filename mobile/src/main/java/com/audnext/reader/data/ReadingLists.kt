package com.audnext.reader.data

import android.content.Context
import android.util.AtomicFile
import com.audnext.reader.core.json
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.BookList
import com.audnext.reader.domain.Entry
import com.audnext.reader.domain.ListUpdate
import com.audnext.reader.domain.Person
import com.audnext.reader.domain.Preview
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

const val PLAY_QUEUE = "00000000-0000-0000-0000-000000000000"

@Serializable private data class LocalOrder(val name: String?, val revision: Long, val ids: List<String>)

data class ListResult<T>(val content: T, val offline: Boolean = false)

/** Persist only an order of identifiers. Offline views are rebuilt from currently licensed books. */
@Singleton
class ReadingLists
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: ReaderDao,
    private val connectivity: Connectivity,
) {
    private val io = Mutex()

    private fun directory(c: Connection) = File(context.noBackupFilesDir, "orders/${c.id}")

    private fun file(c: Connection, id: String) = AtomicFile(File(directory(c), "${UUID.fromString(id)}.json"))

    private fun read(c: Connection, id: String): LocalOrder? = runCatching {
        json.decodeFromString<LocalOrder>(String(file(c, id).readFully()))
    }
        .getOrNull()

    private suspend fun write(c: Connection, id: String, data: LocalOrder) =
        withContext(Dispatchers.IO) {
            io.withLock {
                if ((read(c, id)?.revision ?: -1L) > data.revision) return@withLock
                val output = file(c, id)
                val handle = output.startWrite()
                try {
                    handle.write(json.encodeToString(data).toByteArray())
                    output.finishWrite(handle)
                } catch (e: Exception) {
                    output.failWrite(handle)
                    throw e
                }
            }
        }

    suspend fun forget(c: Connection, id: String) =
        withContext(Dispatchers.IO) {
            io.withLock { file(c, id).delete() }
        }

    private suspend fun cached(c: Connection, id: String? = null): List<BookList> =
        withContext(Dispatchers.IO) {
            val downloaded = dao.downloads(c.id).first().filter { it.valid() }.associateBy { it.bookId }
            io.withLock {
                val files =
                    if (id != null) listOf(id)
                    else
                        directory(c)
                            .listFiles()
                            .orEmpty()
                            .filter { it.extension == "json" }
                            .map { it.nameWithoutExtension }
                files
                    .mapNotNull { key ->
                        val order = read(c, key) ?: return@mapNotNull null
                        val entries =
                            order.ids.mapNotNull { item ->
                                downloaded[item]?.book()?.let { book ->
                                    Entry(item, book.title, Preview(book.durationMs, book.cover?.url))
                                }
                            }
                        if (entries.isEmpty()) null
                        else BookList(key, order.revision, order.name, entries, entries.size)
                    }
                    .sortedWith(compareBy({ it.name != null }, { it.name }))
            }
        }

    private suspend fun <T : Any> request(block: suspend () -> T): T? {
        if (connectivity.network.value == null) return null
        return try {
            withTimeoutOrNull(8_000L) { block() }
        } catch (e: IOException) {
            if (e is SSLException || e is ApiFailure && !e.temporary) throw e
            null
        }
    }

    suspend fun overview(c: Connection): ListResult<List<BookList>> {
        val summaries = request { c.reader.collections(summary = true).items } ?: return ListResult(cached(c), true)
        val valid = summaries.map { it.collectionId }.toSet()
        withContext(Dispatchers.IO) {
            io.withLock {
                directory(c)
                    .listFiles()
                    .orEmpty()
                    .filter { it.extension == "json" && it.nameWithoutExtension !in valid }
                    .forEach { AtomicFile(it).delete() }
            }
        }
        return ListResult(summaries)
    }

    suspend fun load(c: Connection, id: String): ListResult<BookList> {
        val list =
            try {
                request { c.reader.collections(id = id, preview = true).items.single() }
            } catch (error: ApiFailure) {
                if (error.status in setOf(403, 404)) forget(c, id)
                throw error
            }
        if (list == null) {
            val copy = cached(c, id).singleOrNull() ?: error("当前书单没有可离线收听的书，请联网后重试")
            return ListResult(copy, true)
        }
        attempt { write(c, id, LocalOrder(list.name, list.revision, list.items.map { it.itemId })) }
        return ListResult(list)
    }

    suspend fun save(c: Connection, source: BookList, ids: List<String>, name: String? = source.name) {
        val request = source.update(ids, name)
        val saved = c.reader.saveList(source.collectionId, request)
        val revision = (saved["revision"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
        if (revision != null) attempt { write(c, source.collectionId, LocalOrder(name, revision, ids)) }
    }

    /** Never skip a missing volume or guess when multiple editions match. */
    suspend fun nextLocalVolume(c: Connection, current: Book, series: Person): String? =
        withContext(Dispatchers.IO) {
            val volume = series.volume ?: return@withContext null
            dao.downloads(c.id)
                .first()
                .asSequence()
                .filter { it.valid() && it.bookId != current.itemId }
                .map { it.book() }
                .filter { it.libraryId == current.libraryId }
                .singleOrNull { candidate -> candidate.series.any { it.id == series.id && it.volume == volume + 1 } }
                ?.itemId
        }

    suspend fun enqueue(c: Connection, target: String, after: String?) {
        val source = c.reader.collections(id = PLAY_QUEUE).items.single()
        val ids = source.items.map { it.itemId }
        val order = queueOrder(ids, target, after)
        if (ids != order) save(c, source, order)
        else attempt { write(c, PLAY_QUEUE, LocalOrder(null, source.revision, ids)) }
    }
}

internal fun queueOrder(ids: List<String>, target: String, after: String?): List<String> {
    if (target == after) return ids
    if (after == null) return if (target in ids) ids else ids + target
    val result = ids.filterNot { it == target }.toMutableList()
    if (after !in result) result.add(0, after)
    result.add(result.indexOf(after) + 1, target)
    return result
}

/** Only send the visible section we edited. Entries outside this device's scope stay on the server. */
internal fun BookList.update(ids: List<String>, newName: String? = name): ListUpdate {
    val prior = items.map { it.itemId }
    var start = 0
    while (start < minOf(prior.size, ids.size) && prior[start] == ids[start]) start++
    var oldEnd = prior.size
    var newEnd = ids.size
    if (ids.size <= prior.size) {
        while (newEnd > start && oldEnd > start && prior[oldEnd - 1] == ids[newEnd - 1]) {
            oldEnd--
            newEnd--
        }
    }
    return ListUpdate(revision, ids.subList(start, newEnd), newName, prior.subList(start, oldEnd))
}
