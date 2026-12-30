package com.audnext.reader.feature

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    internal var loginTarget by mutableStateOf<LoginTarget?>(null)
    var loginProfile by mutableStateOf<Profile?>(null)
    internal var removingProfile by mutableStateOf<String?>(null)
        private set
    val destination = MutableStateFlow<String?>(null)
    val voice = MutableStateFlow<String?>(null)
    val incoming = MutableStateFlow<BookLink?>(null)
    private val activeReader = MutableStateFlow<ReaderSession?>(null)
    internal val reading = activeReader.asStateFlow()

    init {
        viewModelScope.launch { controls.hub.messages.collect { messages.emit(ReaderNotice(it)) } }
        viewModelScope.launch {
            accounts.current.collect { connection ->
                if (noteDraft?.owner != connection?.id) noteDraft = null
                if (connection != null) {
                    loginCertificate = null
                    loginTarget = null
                    loginProfile = null
                }
            }
        }
        // Start as soon as the account and its saved library are known, even while the
        // main thread is still composing the launch screen. A new login owns new data.
        viewModelScope.launch(Dispatchers.IO) {
            accounts.current.collectLatest { connection ->
                activeReader.value = null
                if (connection == null) return@collectLatest
                val changes = ReaderChanges(connection.trackEdits)
                var feed: HomeFeed? = null
                try {
                    settings.forUser(connection.id).collect { prefs ->
                        val current = feed?.takeIf { it.library == prefs.libraryId }
                            ?: HomeFeed(viewModelScope, connection, prefs.libraryId).also {
                                feed?.cancel()
                                feed = it
                                val network = connection.network.value
                                it.loadHome(network, changes.homeSignal)
                                it.loadRecent(network, changes.listeningSignal, changes.recent)
                            }
                        activeReader.value = ReaderSession(connection, prefs, changes, current)
                    }
                } finally {
                    feed?.cancel()
                }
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
        if (removingProfile != null) return@launch
        loginProfile = forLogin
        loginCertificate = forLogin?.ca
        loginTarget = null
        controls.stopAndWait()
        accounts.signOut(keep)
    }

    fun switch(profile: Profile) = launch {
        if (removingProfile != null) return@launch
        controls.stopAndWait()
        accounts.switchTo(profile)
    }

    internal fun removeProfile(profile: Profile, onRemoved: () -> Unit) = launch("已删除本机记录") {
        if (removingProfile != null) return@launch
        removingProfile = profile.id
        try {
            if (accounts.current.value?.id == profile.id) controls.stopAndWait()
            accounts.removeProfile(profile.id)
            if (loginProfile?.id == profile.id) {
                loginProfile = null
                loginCertificate = null
                loginTarget = null
            }
            onRemoved()
        } finally {
            removingProfile = null
        }
    }

    override fun onCleared() {
        controls.release()
    }
}

/**
 * Screen-local navigation and actions. Large timelines never pass through a route or saved Bundle.
 */
@Stable
class Reader internal constructor(
    val vm: ReaderModel,
    val connection: Connection,
    initialSession: ReaderSession,
    val nav: NavHostController,
    shelf: MutableIntState,
    root: MutableState<String>,
    shared: MutableState<BookLink?>,
    panel: MutableState<String?>,
) {
    val id = connection.id
    var playerBeside by mutableStateOf(false)
    internal var presentation: PlayerMotion? = null
    internal var playerJacket by mutableStateOf<JacketSource?>(null)
    val api
        get() = connection.reader

    val controls = vm.controls
    internal var session by mutableStateOf(initialSession)
    val prefs
        get() = session.preferences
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
    internal val libraryScope by derivedStateOf { LibraryScope(libraries, prefs.libraryId) }
    internal val changes = initialSession.changes
    var sharedBook by shared
    var catalogFocus by mutableIntStateOf(0)
    var shelfPage by shelf
    var section by root
    val listeningSignal
        get() = changes.listeningSignal

    var suggestedTitle by mutableStateOf<Book?>(null)
    val resumeFeed
        get() = session.feed.recent
    internal var requestLocalConsent by mutableStateOf(false)
    var online by mutableStateOf(connection.network.value != null)
    val usingDownloads
        get() =
            !online ||
                (resumeFeed.value == null && resumeFeed.failure?.transportUnavailable() == true)

    val resumeCandidates by derivedStateOf {
        if (online && resumeFeed.failure?.invalidatesContent() == true)
            return@derivedStateOf emptyList()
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
    var foregroundGeneration by changes::foregroundGeneration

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

    fun book(book: Book) = book(book.itemId, book)

    fun book(item: String, preview: Book? = null) {
        go("book/$item")
        val entry = nav.currentBackStackEntry ?: return
        ViewModelProvider(entry)[AlbumPreview::class.java].select(connection, preview)
    }

    fun entity(kind: String, id: String, name: String) = go("entity/$kind/$id/${Uri.encode(name)}")

    fun local(item: String) = downloadIndex[item]

    fun profile() = connection.profile

    fun preferences(change: (Preferences) -> Preferences) = vm.launch {
        vm.settings.set(id, change)
    }

    fun notice(text: String) = vm.notice(text)

    fun play(
        book: Book,
        at: Long? = null,
        offline: Boolean? = null,
        collection: String? = null,
        version: String? = null,
        expand: Boolean = !playerBeside,
        chapter: Boolean = false,
        previewMs: Long? = book.card?.progressMs,
    ) {
        if (vm.accounts.current.value !== connection) return
        val ready = local(book.itemId)?.status == DownloadRow.READY
        controls.open(
            book,
            at,
            if (ready && usingDownloads && offline == null) true else offline,
            collection,
            version,
            chapter,
            previewMs,
        )
        if (expand) go("player")
    }

    @Composable
    fun isFavorite(book: Book): Boolean {
        val albums by changes.albums.state.collectAsStateWithLifecycle()
        return albums.isSaved(book.itemId, book.isFavorite)
    }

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
            if (connection.toggleTrackFavorite(itemId, trackId, saved) &&
                vm.accounts.current.value === connection)
                vm.done(if (saved) "已取消音频收藏" else "已收藏音频")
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
internal class ReaderChanges(val tracks: FavoriteEdits = FavoriteEdits()) {
    var listening by mutableIntStateOf(0)
    var foregroundGeneration by mutableIntStateOf(0)
    val listeningSignal
        get() = listOf(listening, foregroundGeneration)

    var recent by mutableIntStateOf(0)
    val homeSignal
        get() = listOf(listening, foregroundGeneration, recent)

    var sync by mutableIntStateOf(0)
    var notices by mutableIntStateOf(0)
    var lists by mutableIntStateOf(0)
        private set

    val albums = FavoriteEdits()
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
