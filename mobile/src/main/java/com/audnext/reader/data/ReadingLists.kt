package com.audnext.reader.data

import android.content.Context
import android.util.AtomicFile
import com.audnext.reader.core.json
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.BookList
import com.audnext.reader.domain.Entry
import com.audnext.reader.domain.GroupMove
import com.audnext.reader.domain.ListUpdate
import com.audnext.reader.domain.Person
import com.audnext.reader.domain.inAlbumOrder
import com.audnext.reader.domain.isBookListId
import com.audnext.reader.domain.listMember
import com.audnext.reader.domain.missing
import com.audnext.reader.domain.offlineListEntry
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

@Serializable
private data class LocalOrder(
    val name: String?,
    val revision: Long,
    val ids: List<String>,
    val resolved: Map<String, String> = emptyMap(),
)

private fun BookList.localOrder(ids: List<String>, title: String?, revision: Long): LocalOrder {
    val current = ids.toHashSet()
    val resolved =
        items
            .filter { it.listKey in current && it.currentKey != it.listKey && it.trackCurrent }
            .associate { it.listKey to it.currentKey }
    return LocalOrder(title, revision, ids, resolved)
}

data class ListResult<T>(val content: T, val offline: Boolean = false)

/**
 * Persist only an order of identifiers. Offline views are rebuilt from currently licensed books.
 */
@Singleton
class ReadingLists
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: ReaderDao,
) {
    private val io = Mutex()

    private fun directory(c: Connection) = File(context.noBackupFilesDir, "orders/${c.id}")

    private fun file(c: Connection, id: String) =
        AtomicFile(File(directory(c), "${UUID.fromString(id)}.json"))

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
            val downloaded =
                dao.downloads(c.id).first().filter { it.valid() }.associateBy { it.bookId }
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
                        if (!isBookListId(key)) return@mapNotNull null
                        val order = read(c, key) ?: return@mapNotNull null
                        if (order.name.isNullOrBlank()) return@mapNotNull null
                        val entries =
                            order.ids.mapNotNull member@{ item ->
                                val member = listMember(item)
                                val book = downloaded[member.itemId]?.book() ?: return@member null
                                offlineListEntry(book, item, order.resolved[item] ?: item)
                            }
                        if (entries.isEmpty()) null
                        else
                            BookList(
                                key,
                                order.revision,
                                order.name,
                                entries.inAlbumOrder(),
                                entries.size,
                            )
                    }
                    .sortedBy { it.name }
            }
        }

    private suspend fun <T : Any> request(c: Connection, block: suspend () -> T): T? {
        if (c.network.value == null) return null
        return try {
            withTimeoutOrNull(8_000L) { block() }
        } catch (e: IOException) {
            if (e is SSLException || e is ApiFailure && !e.temporary) throw e
            null
        }
    }

    suspend fun overview(c: Connection): ListResult<List<BookList>> {
        val summaries =
            request(c) { c.reader.collections(summary = true).items.filter(BookList::isNamed) }
                ?: return ListResult(cached(c), true)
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
        require(isBookListId(id)) { "这份书单已失效" }
        val list =
            try {
                request(c) {
                    c.reader.collections(id = id, preview = true).items.singleOrNull {
                        it.collectionId == id && it.isNamed
                    } ?: error("这份书单已失效")
                }
            } catch (error: ApiFailure) {
                if (error.status in setOf(403, 404)) forget(c, id)
                throw error
            }
        if (list == null) {
            val copy = cached(c, id).singleOrNull() ?: error("当前书单没有可离线收听的书，请联网后重试")
            return ListResult(copy, true)
        }
        attempt {
            write(c, id, list.localOrder(list.items.map(Entry::listKey), list.name, list.revision))
        }
        return ListResult(list)
    }

    suspend fun save(
        c: Connection,
        source: BookList,
        ids: List<String>,
        name: String = source.label,
    ) {
        val request = source.update(ids, name, c.rules.value.collectionGroupMoves)
        val saved = c.reader.saveList(source.collectionId, request)
        val revision =
            (saved["revision"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.content
                ?.toLongOrNull()
        checkNotNull(revision) { "未收到书单修订号，请刷新后重试" }
        attempt { write(c, source.collectionId, source.localOrder(ids, name, revision)) }
    }

    suspend fun append(c: Connection, source: BookList, selected: List<String>): Int {
        val list =
            if (source.revision == 0L) source
            else {
                val latest = load(c, source.collectionId)
                check(!latest.offline) { "连接站点后才能保存，当前选择仍会保留" }
                latest.content
            }
        val wanted = list.missing(selected)
        val ids = list.items.map(Entry::listKey).toMutableList()
        var revision = list.revision
        var added = 0
        for (chunk in wanted.chunked(384)) {
            val body = list.copy(revision = revision, items = emptyList()).update(chunk)
            try {
                val response = c.reader.saveList(list.collectionId, body)
                revision =
                    (response["revision"] as? kotlinx.serialization.json.JsonPrimitive)
                        ?.content
                        ?.toLongOrNull() ?: error("未收到书单修订号，请刷新后重试")
            } catch (e: Exception) {
                if (added == 0 || e is kotlinx.coroutines.CancellationException) throw e
                error("已加入 $added 项，请刷新书单后继续添加")
            }
            ids.addAll(chunk)
            added += chunk.size
            attempt { write(c, list.collectionId, list.localOrder(ids, list.name, revision)) }
        }
        return added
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
                .singleOrNull { candidate ->
                    candidate.series.any { it.id == series.id && it.volume == volume + 1 }
                }
                ?.itemId
        }
}

/**
 * Only send the visible section we edited. Entries outside this device's scope stay on the server.
 */
internal fun BookList.update(
    ids: List<String>,
    newName: String = label,
    groupMoves: Boolean = false,
): ListUpdate {
    require(isNamed && newName.isNotBlank()) { "书单名称无效" }
    val prior = items.map(Entry::listKey)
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
    val changed = ids.subList(start, newEnd)
    val base = prior.subList(start, oldEnd)
    if (revision > 0 && base.size >= 2 && base.size == changed.size) {
        compactOrder(base, changed, newName, groupMoves)?.let { return it }
    }
    return if (trackCount != null || prior.any { '/' in it } || changed.any { '/' in it })
        ListUpdate(
            revision,
            null,
            newName,
            entries = changed.map(::listMember),
            baseEntries = base.map(::listMember),
        )
    else ListUpdate(revision, changed, newName, base)
}

// Only collapse a pure permutation of intact groups. A full album has its
// own slot even if the list also contains episodes from the same album.
private fun BookList.compactOrder(
    base: List<String>,
    changed: List<String>,
    name: String,
    supported: Boolean,
): ListUpdate? {
    fun groups(keys: List<String>) = keys.groupBy { it.substringBefore('/') to ('/' in it) }
    val before = groups(base)
    val after = groups(changed)
    if (before != after || before.values.flatten() != base || after.values.flatten() != changed)
        return null
    val order = before.values.map { listMember(it.first()) }.toMutableList()
    val wanted = after.values.map { listMember(it.first()) }
    if (order.size == 2 && (trackCount != null || order.any { it.trackId != null })) {
        return ListUpdate(revision, null, name, entries = wanted, baseEntries = order)
    }
    if (!supported || order.size < 2) return null
    // A drag toward the end can cross thousands of groups in a single step.
    val moves = mutableListOf<GroupMove>()
    if (order.drop(1) == wanted.dropLast(1)) {
        moves += GroupMove(order.first(), order.last(), true)
    } else {
        for ((i, member) in wanted.withIndex()) {
            if (member == order[i]) continue
            moves += GroupMove(member, order[i], false)
            order.remove(member)
            order.add(i, member)
        }
    }
    return ListUpdate(revision, null, name, groupMoves = moves)
}
