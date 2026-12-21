package com.audnext.reader.feature

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.download.Downloads
import com.audnext.reader.playback.*
import com.audnext.reader.sync.SyncEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@HiltViewModel
class ReaderModel
@Inject
constructor(
    val appUpdates: com.audnext.reader.update.AppUpdates,
    val accounts: Accounts,
    val settings: Settings,
    val skips: SkipStore,
    val lists: ReadingLists,
    val history: HistoryDao,
    val captions: CaptionStore,
    val dao: ReaderDao,
    val sync: SyncEngine,
    val bookmarks: com.audnext.reader.sync.BookmarkStore,
    val connectivity: Connectivity,
    val downloads: Downloads,
    val controls: Controls,
) : ViewModel() {
    internal val messages = MutableSharedFlow<ReaderNotice>(extraBufferCapacity = 8)
    // Hold public onboarding information across rotation. Passwords and codes remain in the form.
    internal var noteDraft by mutableStateOf<NoteDraft?>(null)
    var loginCertificate by mutableStateOf<String?>(null)
    var loginRules by mutableStateOf<Site?>(null)
    var loginProfile by mutableStateOf<Profile?>(null)
    val destination = MutableStateFlow<String?>(null)
    val voice = MutableStateFlow<String?>(null)
    val incoming = MutableStateFlow<BookLink?>(null)
    // A new login is a new scope, even when it belongs to the same account.
    private var session: Connection? = null
    private var updates = ReaderChanges()

    internal fun changesFor(connection: Connection): ReaderChanges {
        if (session !== connection) {
            updates = ReaderChanges()
            session = connection
        }
        return updates
    }

    init {
        viewModelScope.launch { controls.hub.messages.collect { messages.emit(ReaderNotice(it)) } }
        viewModelScope.launch {
            accounts.current.collect {
                if (noteDraft?.owner != it?.id) noteDraft = null
                if (it == null) {
                    session = null
                    updates = ReaderChanges()
                    return@collect
                }
                loginCertificate = null
                loginRules = null
                loginProfile = null
            }
        }
    }

    fun intent(intent: Intent) {
        if (intent.action == "android.media.action.MEDIA_PLAY_FROM_SEARCH") {
            voice.value =
                (intent.getStringExtra(android.app.SearchManager.QUERY)
                        ?: intent.getStringExtra("android.intent.extra.title")
                        ?: intent.getStringExtra("android.intent.extra.artist"))
                    .orEmpty()
                    .trim()
                    .take(120)
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            incoming.value = BookLink.parse(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
            if (incoming.value == null) notice("请分享 Audnext 书籍详情链接")
        }
        destination.value =
            when (intent.action) {
                ACTION_OPEN_PLAYER -> "player"
                "com.audnext.reader.FIND" -> "find"
                else -> null
            }
    }

    fun notice(text: String) {
        messages.tryEmit(ReaderNotice(text))
    }

    internal fun done(text: String) {
        messages.tryEmit(ReaderNotice(text, NoticeKind.DONE))
    }

    fun launch(success: String? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            attempt { block() }
                .onFailure { messages.tryEmit(ReaderNotice(it.explain(), NoticeKind.ERROR)) }
                .onSuccess { if (success != null) done(success) }
        }
    }

    fun leave(keep: Boolean = false, forLogin: Profile? = null) = launch {
        loginProfile = forLogin
        loginCertificate = forLogin?.ca
        loginRules = null
        controls.stopAndWait()
        accounts.signOut(keep)
    }

    fun switch(profile: Profile) = launch {
        controls.stopAndWait()
        accounts.switchTo(profile)
    }

    override fun onCleared() {
        controls.release()
    }
}

/**
 * Screen-local navigation and actions. Large timelines never pass through a route or saved Bundle.
 */
@Stable
class Reader(
    val vm: ReaderModel,
    val connection: Connection,
    val nav: NavHostController,
    shelf: MutableIntState,
    root: MutableState<String>,
    shared: MutableState<BookLink?>,
    panel: MutableState<String?>,
) {
    val id = connection.id
    var playerBeside by mutableStateOf(false)
    internal var presentation: PlayerMotion? = null
    val api
        get() = connection.reader

    val controls = vm.controls
    var prefs by mutableStateOf(Preferences())
    var downloads by mutableStateOf<List<DownloadRow>>(emptyList())
    internal var grants by mutableStateOf<Map<String, DownloadAccess.Grant>>(emptyMap())
    val mayDownload
        get() = online && site.downloadChannelOpen && grants.isNotEmpty()

    val showDownloads
        get() = mayDownload || downloads.isNotEmpty()

    fun mayDownload(book: Book) =
        online && site.allowsDownload(book) && grants[book.itemId]?.version == book.mediaVersionId

    var availableDownloads by mutableStateOf<List<DownloadRow>>(emptyList())
    val availableInLibrary by derivedStateOf {
        val libraryId = prefs.libraryId
        if (libraryId == null) availableDownloads
        else availableDownloads.filter { it.book().libraryId == libraryId }
    }
    val availableIds by derivedStateOf { availableDownloads.mapTo(mutableSetOf()) { it.bookId } }
    private val downloadIndex by derivedStateOf { downloads.associateBy { it.bookId } }
    var recent by mutableStateOf<List<RecentRow>>(emptyList())
    var offlineCovers by mutableStateOf<Map<String, java.io.File>>(emptyMap())
    var libraries by mutableStateOf<List<Library>>(emptyList())
    internal val changes = vm.changesFor(connection)
    var sharedBook by shared
    var catalogFocus by mutableIntStateOf(0)
    var shelfPage by shelf
    var section by root
    val listeningSignal
        get() = listOf(changes.listening, foregroundGeneration)

    var suggestedTitle by mutableStateOf<Book?>(null)
    var resumeFeed by mutableStateOf(Load<Page<Entry>>())
    var online by mutableStateOf(true)
    val usingDownloads
        get() =
            !online ||
                (resumeFeed.value == null && resumeFeed.failure?.transportUnavailable() == true)

    val resumeCandidates by derivedStateOf {
        val confirmed = resumeFeed.value?.items
        val library = prefs.libraryId
        // A server response, including an empty continue list, is authoritative for
        // acknowledged books. Never replace a newer local write before its receipt.
        val local =
            recent
                .asSequence()
                .filter { confirmed == null || it.unconfirmed }
                .map { it to it.book() }
                .filter { (_, book) -> library == null || book.libraryId == library }
                .filter { (_, book) -> !usingDownloads || book.itemId in availableIds }
                .take(12)
                .map { (row, book) ->
                    val card = book.card ?: Card(authors = listOf(book.authorLine))
                    book.copy(card = card.copy(progressMs = row.position().bookMs))
                }
                .toList()
        (local + if (usingDownloads) emptyList() else confirmed.orEmpty().map { it.book() })
            .distinctBy { it.itemId }
    }
    val firstPlay by derivedStateOf {
        resumeCandidates.firstOrNull()
            ?: if (usingDownloads) availableInLibrary.firstOrNull()?.book()
            else
                suggestedTitle?.takeIf {
                    it.canListen &&
                        (prefs.libraryId == null ||
                            it.libraryId.isEmpty() ||
                            prefs.libraryId == it.libraryId)
                }
    }
    // Keep fast position ticks inside the player. Lists only need the identity and transport state.
    var currentTitleId by mutableStateOf<String?>(null)
    var playingId by mutableStateOf<String?>(null)
    var sheet by panel
    internal var addToList by mutableStateOf<ListTarget?>(null)
    var shortcuts by mutableStateOf<BookShortcuts?>(null)
    var account by mutableStateOf<Account?>(null)
    var site by mutableStateOf(connection.profile.site)
    var enteredBackground = 0L
    var foregroundGeneration by mutableIntStateOf(0)

    fun go(route: String) {
        sheet = null
        if (route == "player") {
            presentation?.let {
                it.show()
                return
            }
        }
        nav.navigate(route) { launchSingleTop = true }
    }

    fun back() {
        presentation
            ?.takeIf { it.visible }
            ?.let {
                it.close()
                return
            }
        if (nav.previousBackStackEntry != null) nav.popBackStack() else tab("home")
    }

    internal val reselected = MutableSharedFlow<String>(extraBufferCapacity = 1)

    internal fun selectBottomItem(route: String) {
        if (nav.currentDestination?.route == route) reselected.tryEmit(route) else tab(route)
    }

    fun tab(route: String) {
        sheet = null
        presentation?.close()
        // Return each bottom destination to its root before saving the tab's state.
        // A detail or search page must never replace the tab when it is reselected.
        if (nav.currentDestination?.route !in mainSections) nav.popBackStack(section, false)
        if (nav.currentDestination?.route == route) return
        nav.navigate(route) {
            launchSingleTop = true
            restoreState = true
            popUpTo(nav.graph.startDestinationId) { saveState = true }
        }
    }

    fun search() {
        catalogFocus++
        go("find")
    }

    fun book(item: String) = go("book/$item")

    fun entity(kind: String, id: String, name: String) = go("entity/$kind/$id/${Uri.encode(name)}")

    fun local(item: String) = downloadIndex[item]

    fun profile() = connection.profile

    fun preferences(change: (Preferences) -> Preferences) = vm.launch {
        vm.settings.set(id, change)
    }

    fun notice(text: String) = vm.notice(text)

    fun play(
        item: String,
        at: Long? = null,
        offline: Boolean? = null,
        collection: String? = null,
        version: String? = null,
        expand: Boolean = !playerBeside,
        chapter: Boolean = false,
    ) {
        if (vm.accounts.current.value !== connection) return
        val ready = local(item)?.status == DownloadRow.READY
        controls.open(
            item,
            at,
            if (ready && usingDownloads && offline == null) true else offline,
            collection,
            version,
            chapter,
        )
        if (expand) go("player")
    }

    fun isFavorite(book: Book): Boolean = changes.favorite(book)

    fun favorite(book: Book) {
        if (vm.accounts.current.value !== connection) return
        vm.launch {
            changes.toggle(book) { to ->
                if (to) api.favorite(book.itemId) else api.unfavorite(book.itemId)
                if (vm.accounts.current.value === connection)
                    vm.done(if (to) "已收藏专辑" else "已取消专辑收藏")
            }
        }
    }

    fun favoriteTrack(itemId: String, trackId: String, saved: Boolean) {
        if (vm.accounts.current.value !== connection || !site.trackFavorites) return
        vm.launch {
            changes.tracks.toggle(trackId, saved) { to ->
                if (to) api.favoriteTrack(itemId, trackId) else api.unfavoriteTrack(itemId, trackId)
                if (vm.accounts.current.value === connection)
                    vm.done(if (to) "已收藏音频" else "已取消音频收藏")
            }
        }
    }

    fun download(book: Book) {
        if (local(book.itemId) != null) {
            go("downloads")
            return
        }
        if (!mayDownload(book) || vm.accounts.current.value !== connection) return
        vm.launch("已加入下载队列") {
            vm.downloads.start(connection, book)
        }
    }

    fun addMark(book: Book, at: Long, note: String? = null) {
        if (book.timeline == null) return
        vm.launch("已添加书签") {
            vm.bookmarks.add(id, book, at, note)
            vm.sync.sendSoon(connection)
        }
    }
}

val LocalReader = staticCompositionLocalOf<Reader> { error("未连接站点") }
val reader: Reader
    @Composable get() = LocalReader.current

/** Invalidate only the resources changed by a successful write. */
@Stable
internal class ReaderChanges {
    var listening by mutableIntStateOf(0)
    var recent by mutableIntStateOf(0)
    var sync by mutableIntStateOf(0)
    var notices by mutableIntStateOf(0)
    var lists by mutableIntStateOf(0)
        private set

    private val albums = FavoriteEdits()
    val tracks = FavoriteEdits()
    val favorites
        get() = albums.revision

    private val listVersions = mutableStateMapOf<String, Int>()

    fun listVersion(id: String) = listVersions[id] ?: 0

    fun listChanged(id: String) {
        listVersions[id] = listVersion(id) + 1
        lists++
    }

    fun favorite(book: Book): Boolean = albums.value(book.itemId, book.isFavorite)

    fun reconcile(book: Book, beforeRead: Int) =
        albums.reconcile(book.itemId, book.isFavorite, beforeRead)

    suspend fun toggle(book: Book, save: suspend (Boolean) -> Unit) =
        albums.toggle(book.itemId, book.isFavorite, save)
}

/** A separate instance and refresh signal for albums and tracks within each login. */
@Stable
internal class FavoriteEdits {
    var revision by mutableIntStateOf(0)
        private set

    private val overrides = mutableStateMapOf<String, Boolean>()
    private val pending = mutableSetOf<String>()

    fun value(id: String, saved: Boolean): Boolean = overrides[id] ?: saved

    fun reconcile(id: String, saved: Boolean, beforeRead: Int) {
        if (beforeRead == revision && id !in pending && id in overrides) overrides[id] = saved
    }

    fun reconcile(timeline: Timeline, snapshot: FavoriteTracks, beforeRead: Int) {
        if (overrides.isEmpty() || snapshot.mediaVersionId != timeline.mediaVersionId) return
        for (track in timeline.tracks) {
            if (track.trackId in overrides)
                reconcile(track.trackId, track.trackId in snapshot.trackIds, beforeRead)
        }
    }

    suspend fun toggle(id: String, saved: Boolean, save: suspend (Boolean) -> Unit) {
        if (!pending.add(id)) return
        val previous = overrides[id]
        val next = !value(id, saved)
        overrides[id] = next
        try {
            save(next)
            revision++
        } catch (failure: Throwable) {
            if (previous == null) overrides.remove(id) else overrides[id] = previous
            throw failure
        } finally {
            pending.remove(id)
        }
    }
}
