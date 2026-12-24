@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.SessionError
import com.audnext.reader.data.*
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Entry
import com.audnext.reader.domain.clock
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future

/**
 * Android Auto browses the same authorized collections as the handset. Browsers receive opaque item
 * IDs and display text only. Media URLs, file locations and authentication stay in the service.
 */
internal open class CarCatalog(
    private val accounts: Accounts,
    private val dao: ReaderDao,
    private val lists: ReadingLists,
    private val originQueue: () -> OriginQueue?,
) : MediaLibrarySession.Callback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val folders =
        linkedMapOf(
            "root" to "Audnext",
            "recent" to "继续收听",
            "offline" to "离线下载",
            "favorites" to "我的收藏",
            "collections" to "书单与新书",
            "new" to "最近入库",
            OriginPlayer.CURRENT to "当前播放",
            OriginPlayer.FAVORITES to "喜欢",
            OriginPlayer.LOCAL to "本地",
        )

    fun release() {
        scope.cancel()
    }

    private suspend fun account(): Connection? {
        accounts.ready.first { it }
        return accounts.current.value
    }

    private fun folder(id: String, title: String? = folders[id]) =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    private fun entry(
        c: Connection,
        book: Book,
        position: Long? = book.card?.progressMs,
        list: String? = null,
        row: Entry? = null,
    ): MediaItem {
        val summary =
            listOfNotNull(
                    row?.title?.takeIf { row.track != null },
                    book.authorLine.takeIf(String::isNotBlank),
                    position?.takeIf { it > 0 }?.let { "听至 ${clock(it)}" },
                )
                .joinToString(" · ")
        return MediaItem.Builder()
            .setMediaId("${c.id}|" + if (list == null) book.itemId else "$list/${row?.listKey ?: book.itemId}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(row?.listTitle ?: book.title)
                    .setSubtitle(summary)
                    .setArtist(book.authorLine)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    private suspend fun recent(c: Connection): List<MediaItem> {
        val last = dao.recent(c.id).first()
        val result =
            withTimeoutOrNull(3000) {
                attempt { c.reader.recent(limit = 30).items.map { entry(c, it.book()) } }
                    .getOrNull()
            }
        val cached =
            last
                .filter { result == null || it.unconfirmed }
                .map { entry(c, it.book(), it.position().bookMs) }
        return (cached + result.orEmpty()).distinctBy { it.mediaId }
    }

    private suspend fun collection(c: Connection, parent: String): List<MediaItem> {

        return when (parent) {
            "root" ->
                buildList {
                    add(folder("recent"))
                    if (dao.downloads(c.id).first().any { it.valid() }) add(folder("offline"))
                    add(folder("favorites"))
                    add(folder("collections"))
                }
            "collections" -> {
                val overview = lists.overview(c)
                val newBooks = if (overview.offline) emptyList() else listOf(folder("new"))
                newBooks +
                    overview.content.map {
                        folder("collection/${c.id}|${it.collectionId}", it.label)
                    }
            }
            "recent" -> recent(c)
            "offline" ->
                dao.downloads(c.id).first().filter { it.valid() }.map { entry(c, it.book()) }
            "new" -> c.reader.home().recentlyAdded.filter { it.canListen }.map { entry(c, it) }
            "favorites" ->
                c.reader
                    .favorites(limit = 100)
                    .items
                    .filter { it.item.canListen }
                    .map { entry(c, it.item) }
            else -> {
                if (parent.startsWith("collection/")) {
                    val id = collectionId(c, parent)
                    lists
                        .load(c, id)
                        .content
                        .items
                        .filter(Entry::playable)
                        .map { entry(c, it.book(), list = id, row = it) }
                } else emptyList()
            }
        }
    }

    private suspend fun search(c: Connection, raw: String): List<MediaItem> {
        val q = raw.trim().take(120)
        if (q.isEmpty()) return recent(c)
        return attempt {
            c.reader
                .books(
                    query = q,
                    sort = "relevance",
                    availability = "available",
                    audio = true,
                    limit = 60,
                )
                .items
                .map { entry(c, it) }
        }
            .getOrElse {
                collection(c, "offline").filter {
                    it.mediaMetadata.title.toString().contains(q, true)
                }
            }
    }

    private fun scoped(c: Connection, raw: String): String {
        require(raw.substringBefore('|') == c.id && '|' in raw) { "账号已切换，请重新选择书籍" }
        return raw.substringAfter('|')
    }

    private fun collectionId(c: Connection, raw: String) =
        UUID.fromString(scoped(c, raw.removePrefix("collection/"))).toString()

    private suspend fun resolve(c: Connection, mediaId: String): MediaItem {
        val raw = scoped(c, mediaId)
        val list = if ('/' in raw) UUID.fromString(raw.substringBefore('/')).toString() else null
        val key = raw.substringAfter('/')
        val row = list?.let { lists.load(c, it).content.items.single { item -> item.listKey == key && item.playable } }
        val id = row?.itemId ?: UUID.fromString(key).toString()
        val local = dao.download(c.id, id)?.takeIf { it.valid() }?.book()
        val book = local ?: c.reader.book(id)
        require(book.canListen)
        return entry(c, book, list = list, row = row)
    }

    private fun originItem(id: String, source: String? = null): MediaItem {
        val queue = originQueue() ?: error("暂无播放内容")
        val index = queue.indexOf(id, source) ?: error("播放列表已变化，请刷新")
        return queue.item(index)
    }

    private fun <T : Any> result(
        block: suspend (Connection) -> LibraryResult<T>
    ): ListenableFuture<LibraryResult<T>> = scope.future {
        val c =
            account()
                ?: return@future LibraryResult.ofError<T>(
                    SessionError(
                        SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED,
                        "请先在手机上登录 Audnext",
                    )
                )
        attempt { block(c).also { check(accounts.current.value === c) { "账号已切换" } } }
            .getOrElse {
                LibraryResult.ofError<T>(SessionError(SessionError.ERROR_IO, it.explain()))
            }
    }

    private fun pageOf(items: List<MediaItem>, page: Int, size: Int, params: LibraryParams?) =
        LibraryResult.ofItemList(
            items
                .drop((page.toLong() * size).coerceIn(0, items.size.toLong()).toInt())
                .take(size.coerceAtLeast(0)),
            params,
        )

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        params: LibraryParams?,
    ) = Futures.immediateFuture(LibraryResult.ofItem(folder("root"), params))

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = result { c ->
        // Origin Player passes its own zero-based page in the browser options, without the
        // standard page size. Keep Android Auto's normal library and pagination independent.
        when (parentId) {
            OriginPlayer.CURRENT -> {
                val options = params?.extras
                val custom = options?.containsKey(OriginPlayer.PAGE) == true
                val items =
                    if (custom) originQueue()?.page(options.getInt(OriginPlayer.PAGE), OriginPlayer.PAGE_SIZE)
                    else originQueue()?.page(page, pageSize)
                return@result LibraryResult.ofItemList(items.orEmpty(), params)
            }
            OriginPlayer.FAVORITES, OriginPlayer.LOCAL ->
                return@result LibraryResult.ofItemList(emptyList(), params)
            "root" -> if (browser.packageName == OriginPlayer.PACKAGE)
                return@result pageOf(listOf(folder(OriginPlayer.CURRENT)), page, pageSize, params)
        }
        pageOf(
            collection(c, if (params?.isRecent == true) "recent" else parentId),
            page,
            pageSize,
            params,
        )
    }

    override fun onGetItem(session: MediaLibrarySession, browser: ControllerInfo, mediaId: String) =
        result<MediaItem> { c ->
            val item =
                when {
                    mediaId in folders -> folder(mediaId)
                    OriginPlayer.isItem(mediaId) -> originItem(mediaId)
                    mediaId.startsWith("collection/") -> {
                        val id = collectionId(c, mediaId)
                        folder(mediaId, lists.load(c, id).content.label)
                    }
                    else -> resolve(c, mediaId)
                }
            LibraryResult.ofItem(item, null)
        }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        query: String,
        params: LibraryParams?,
    ) =
        result<Void> { c ->
            val matched = search(c, query)
            session.notifySearchResultChanged(browser, query, matched.size, params)
            LibraryResult.ofVoid(params)
        }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ) = result<ImmutableList<MediaItem>> { c -> pageOf(search(c, query), page, pageSize, params) }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
        val c = account() ?: error("需要先登录")
        val requested = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: error("请选择一本书")
        val query = requested.requestMetadata.searchQuery
        val book =
            when {
                OriginPlayer.isItem(requested.mediaId) ->
                    originItem(requested.mediaId, requested.requestMetadata.extras?.getString(OriginPlayer.LIST))
                query != null -> search(c, query).firstOrNull() ?: error("没有匹配的书")
                else -> resolve(c, requested.mediaId)
            }
        check(accounts.current.value === c)
        MediaSession.MediaItemsWithStartPosition(listOf(book), 0, startPositionMs)
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
        val c = account() ?: error("需要先登录")
        val item = recent(c).firstOrNull() ?: error("暂无续听内容")
        check(accounts.current.value === c)
        MediaSession.MediaItemsWithStartPosition(listOf(item), 0, C.TIME_UNSET)
    }
}
