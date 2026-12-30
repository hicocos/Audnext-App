@file:OptIn(
    ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.audnext.reader.feature

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.*
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun Audnext(vm: ReaderModel) {
    var guestAbout by rememberSaveable { mutableStateOf(false) }
    val ready by vm.accounts.ready.collectAsStateWithLifecycle()
    val connection by vm.accounts.current.collectAsStateWithLifecycle()
    val material by vm.settings.material.collectAsStateWithLifecycle(initialValue = null)
    val theme by vm.settings.theme.collectAsStateWithLifecycle("system")
    val activeReader by vm.reading.collectAsStateWithLifecycle()
    val session = activeReader?.takeIf { it.connection === connection }
    val preferences = session?.preferences
    val nav = key(connection?.id) { rememberNavController() }
    val entry by nav.currentBackStackEntryAsState()
    val compactWidth =
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width <
            with(LocalDensity.current) { 720.dp.toPx() }
    val playerVisible by
        remember(entry) {
                entry?.savedStateHandle?.getStateFlow(PLAYER_OPEN, false)
                    ?: kotlinx.coroutines.flow.MutableStateFlow(false)
            }
            .collectAsStateWithLifecycle()
    val artworkStatusBar =
        compactWidth && entry?.destination?.route == "book/{id}" && !playerVisible
    val bedtime =
        entry?.destination?.route in setOf("player", "captions") && preferences?.nightPlayer == true
    val appearance = preferences?.appearance ?: Appearance(theme)
    val density = LocalDensity.current
    val scaled =
        remember(density, appearance.fontSize) {
            Density(
                density.density,
                density.fontScale * appearance.fontSize.coerceIn(80, 150) / 100f,
            )
        }
    val snackbar = remember(connection?.id) { SnackbarHostState() }
    val windows = remember(snackbar) { NoticeWindows(snackbar) }
    val currentRoute by rememberUpdatedState(entry?.destination?.route)
    LaunchedEffect(snackbar) {
        vm.messages.collectLatest {
            snackbar.currentSnackbarData?.dismiss()
            // On the player the error and its recovery controls are already visible.
            val state = vm.controls.state.value
            val overlayOpen =
                nav.currentBackStackEntry?.savedStateHandle?.get<Boolean>(PLAYER_OPEN) == true
            if (
                (overlayOpen || currentRoute in setOf("player", "captions")) &&
                    state.error == it.message
            )
                return@collectLatest
            snackbar.showSnackbar(it)
        }
    }
    LaunchedEffect(snackbar) {
        var previous: String? = null
        vm.controls.state
            .map { it.error }
            .distinctUntilChanged()
            .collect { issue ->
                val shown = snackbar.currentSnackbarData
                if (shown != null && shown.visuals.message == previous) shown.dismiss()
                previous = issue
            }
    }
    CompositionLocalProvider(LocalDensity provides scaled, LocalNotices provides windows) {
        ReaderTheme(
            appearance.theme,
            preferences?.accent ?: SYSTEM_ACCENT,
            preferences?.trueBlack == true,
            bedtime,
            material?.liquidGlass == true,
            artworkStatusBar = artworkStatusBar,
        ) {
            Surface(Modifier.fillMaxSize(), color = colors.surface) {
                val account = connection
                GlassBackdrop(
                    material ?: MaterialPreferences(),
                    account?.id,
                    currentRoute == "player",
                    preferences?.trueBlack == true,
                    bedtime,
                ) {
                    if (ready && material != null) {
                        UpdateReminder(vm.appUpdates) {
                            if (account == null) guestAbout = true
                            else if (currentRoute != "about")
                                nav.navigate("about") { launchSingleTop = true }
                        }
                    }
                    LaunchedEffect(account) { if (account != null) guestAbout = false }
                    when {
                        material == null || !ready || (account != null && preferences == null) ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Logo(49.dp)
                            }
                        account == null ->
                            Box(Modifier.fillMaxSize()) {
                                val loginState =
                                    androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                                if (guestAbout) {
                                    androidx.activity.compose.BackHandler { guestAbout = false }
                                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                                        AboutScreen(vm, null) { guestAbout = false }
                                    }
                                } else
                                    loginState.SaveableStateProvider("login") {
                                        LoginScreen(vm) { guestAbout = true }
                                    }
                                ReaderToastHost(
                                    snackbar,
                                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                                )
                            }
                        else ->
                            key(account.id) {
                                Connected(
                                    vm,
                                    account,
                                    snackbar,
                                    requireNotNull(session),
                                    nav,
                                    compactWidth,
                                )
                            }
                    }
                }
            }
        }
    }
}

private val linkSaver =
    Saver<BookLink?, String>(
        save = { it?.address() },
        restore = { BookLink.parse(it) },
    )

@Composable
private fun Connected(
    vm: ReaderModel,
    connection: Connection,
    snackbar: SnackbarHostState,
    session: ReaderSession,
    nav: androidx.navigation.NavHostController,
    compactWidth: Boolean,
) {
    val shelf = rememberSaveable(connection.id) { mutableIntStateOf(0) }
    val section = rememberSaveable(connection.id) { mutableStateOf("home") }
    val shared =
        rememberSaveable(connection.id, stateSaver = linkSaver) { mutableStateOf<BookLink?>(null) }
    val panel = rememberSaveable(connection.id) { mutableStateOf<String?>(null) }
    val r =
        remember(vm, connection, nav) {
            Reader(vm, connection, session, nav, shelf, section, shared, panel)
        }
    val network by connection.network.collectAsStateWithLifecycle()
    ReconnectLocalSite(r)
    val feed = session.feed
    val listening = r.listeningSignal
    val recentRevision = r.changes.recent
    LaunchedEffect(feed, network, listening, recentRevision, feed.recent.nonce) {
        feed.loadRecent(network, listening, recentRevision)
    }
    SideEffect {
        r.session = session
        r.online = network != null
    }
    val current by nav.currentBackStackEntryAsState()
    // NavHost publishes the initial entry after its first composition. Reserve the dock
    // in that very first layout as well, so it doesn't appear after the page.
    val route = current?.destination?.route ?: r.section
    LaunchedEffect(route) {
        if (route in mainSections) r.section = route
    }
    LifecycleResumeEffect(r) {
        if (
            r.enteredBackground > 0 && SystemClock.elapsedRealtime() - r.enteredBackground > 30_000L
        ) {
            connection.downloadAccess.recheck()
            r.foregroundGeneration++
        }
        onPauseOrDispose { r.enteredBackground = SystemClock.elapsedRealtime() }
    }
    LaunchedEffect(r.foregroundGeneration) {
        if (r.foregroundGeneration > 0 && !connection.localPaused) {
            vm.controls.hub.audioFavorites.reload()
            vm.controls.refreshPaused()
            r.currentTitleId?.let { item ->
                launch { attempt { vm.skips.refresh(connection, item) } }
            }
            launch { attempt { connection.refreshAccount() } }
            launch {
                attempt { connection.refreshSite() }
                if (connection.rules.value.downloadChannelOpen) {
                    connection.downloadAccess.grants.value.entries
                        .distinctBy { it.value.library }
                        .forEach { (id, _) ->
                            attempt { connection.detail(id) }
                        }
                }
            }
            launch {
                if (vm.sync.hasWork(r.id)) vm.sync.sendSoon(connection)
            }
        }
    }
    LaunchedEffect(r) {
        launch { connection.status.collect { r.account = it } }
        launch {
            var prior: String? = null
            r.controls.state
                .map { state -> state.itemId?.takeIf { state.owner == r.id && !state.finished } }
                .distinctUntilChanged()
                .collect { current ->
                    if (prior != null && current != prior) r.changes.listening++
                    r.currentTitleId = current
                    prior = current
                }
        }
        launch {
            vm.controls.state
                .map { state ->
                    state.itemId?.takeIf {
                        state.owner == r.id &&
                            state.playRequested &&
                            !state.finished &&
                            state.error == null
                    }
                }
                .distinctUntilChanged()
                .collect { r.playingId = it }
        }
        launch { connection.downloadAccess.grants.collect { r.grants = it } }
        launch {
            connection.rules.collect {
                r.site = it
                if (!it.downloadChannelOpen) connection.downloadAccess.clear()
            }
        }
        launch {
            vm.dao.downloads(r.id).collect { records ->
                r.downloads = records
                r.availableDownloads = records.filter { it.valid() }
            }
        }
        launch { vm.dao.recent(r.id).collect { r.recent = it } }
        launch {
            vm.voice.collect { query ->
                if (query != null) {
                    // A tag or voice search shows choices. Trusted media controllers
                    // can play directly through the media library callback.
                    if (query.isEmpty() && r.controls.state.value.itemId != null) {
                        r.go("player")
                        vm.voice.value = null
                    } else r.go("find")
                }
            }
        }
        launch {
            vm.destination.collect { target ->
                if (target == "player" || target == "find") r.go(target)
                vm.destination.value = null
            }
        }
    }
    // Expiration and time changes need to invalidate offline lists even when Room hasn't emitted.
    LaunchedEffect(r, r.foregroundGeneration, r.downloads) {
        if (r.downloads.none { it.status == DownloadRow.READY }) return@LaunchedEffect
        while (isActive) {
            val now = System.currentTimeMillis()
            val playable = r.downloads.filter { it.valid(now) }
            r.availableDownloads = playable
            val nextExpiry = playable.minOfOrNull { it.validUntil }?.minus(now) ?: 60_000L
            delay(nextExpiry.coerceIn(1_000L, 60_000L))
        }
    }
    LaunchedEffect(r, r.availableDownloads) {
        val ready = r.availableDownloads
        r.offlineCovers =
            withContext(Dispatchers.IO) {
                ready
                    .mapNotNull { row -> vm.downloads.storage.cover(row)?.let { row.bookId to it } }
                    .toMap()
            }
    }
    LaunchedEffect(r, r.foregroundGeneration, connection.localHttp != null && network != null) {
        if (connection.localPaused) return@LaunchedEffect
        launch {
            attempt {
                val results = mutableListOf<Library>()
                var cursor: String? = null
                do {
                    val page = connection.reader.libraries(cursor = cursor)
                    results.addAll(page.items)
                    cursor = page.nextCursor
                } while (cursor != null && page.items.isNotEmpty())
                r.libraries = results
                if (r.prefs.libraryId != null && results.none { it.libraryId == r.prefs.libraryId })
                    r.preferences { it.copy(libraryId = null) }
            }
        }
    }

    val fold = hinge()
    val motion = rememberPlayerMotion(r, current)
    val illuminated =
        route != "captions" &&
            !(r.prefs.nightPlayer && (route == "player" || motion?.visible == true))
    val soundLight = rememberSoundLight(r, illuminated)
    val viewport = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val jackets = if (glass.clear && glass.motion && !fold.split && compactWidth && viewport.width < viewport.height)
        remember(r, viewport, r.prefs.libraryId) { JacketTransition() } else null
    CompositionLocalProvider(
        LocalSoundLight provides soundLight.takeUnless { motion?.visible == true },
        LocalReader provides r,
        LocalJacketTransition provides jackets,
        LocalHinge provides fold,
        LocalPlayerMotion provides motion,
    ) {
        val showBar = route != "player" && route != "captions" && !WindowInsets.isImeVisible
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                modifier =
                    Modifier.semantics { if (motion?.visible == true) hideFromAccessibility() }
                        .graphicsLayer {
                            // The page keeps scroll state and its dock anchor, but does not draw
                            // beneath a fully expanded opaque player.
                            alpha = if (motion?.amount == 1f) 0f else 1f
                        },
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                snackbarHost = {
                    if (motion?.visible != true)
                        ReaderToastHost(
                            snackbar,
                            if (showBar) Modifier
                            else Modifier.navigationBarsPadding().imePadding(),
                        )
                },
                contentWindowInsets =
                    WindowInsets.safeDrawing.only(
                        if (glass.enabled && route == "player") WindowInsetsSides.Horizontal
                        else WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    ),
                bottomBar = {
                    if (showBar) ReaderBottomBar(route)
                },
            ) { padding ->
                val underDock = showBar && dockOverContent(route)
                val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
                val insets =
                    if (underDock)
                        PaddingValues(
                            start = padding.calculateStartPadding(direction),
                            top = padding.calculateTopPadding(),
                            end = padding.calculateEndPadding(direction),
                        )
                    else padding
                CompositionLocalProvider(
                    LocalDockInset provides
                        if (underDock) padding.calculateBottomPadding() else 0.dp
                ) {
                    BrowsingLayout(
                        route,
                        Modifier.fillMaxSize()
                            .glassSource(if (underDock) glass.page else null, glass.wallpaper)
                            .padding(insets)
                            .consumeWindowInsets(padding)
                            .imePadding(),
                    ) {
                        NavHost(
                            nav,
                            "home",
                            Modifier.widthIn(max = if (fold.split) Dp.Infinity else 1120.dp)
                                .fillMaxSize(),
                            enterTransition = {
                                if (initialState.destination.route in mainSections &&
                                    targetState.destination.route in mainSections)
                                    EnterTransition.None
                                else fadeIn(tween(180))
                            },
                            exitTransition = {
                                if (initialState.destination.route in mainSections &&
                                    targetState.destination.route in mainSections)
                                    ExitTransition.None
                                else fadeOut(tween(125))
                            },
                        ) {
                            composable("home") { HomeScreen() }
                            composable("discover") { DiscoverScreen() }
                            composable("browse/{kind}") { DiscoveryIndex(it.arg("kind")) }
                            composable("find") { FindScreen() }
                            composable("shelf") { ShelfScreen() }
                            composable("favorite-tracks/{id}") {
                                Column(Modifier.fillMaxSize()) { FavoriteTrackList(it.arg("id")) }
                            }
                            composable("me") { ProfileScreen() }
                            composable("book/{id}") {
                                DetailScreen(
                                    it.arg("id"),
                                    if (compactWidth) padding.calculateTopPadding() else 0.dp,
                                )
                            }
                            composable("entity/{kind}/{id}/{name}") {
                                EntityBooks(it.arg("kind"), it.arg("id"), it.arg("name"))
                            }
                            composable("list/{id}") { ListScreen(it.arg("id")) }
                            composable("journal") { ListeningJournal() }
                            composable("calendar/{day}") { ListeningCalendar(it.arg("day")) }
                            composable("marks") { BookmarkIndex() }
                            composable("downloads") { DownloadsScreen() }
                            composable("connection") { ConnectionCheck() }
                            composable("connection/{id}") { ConnectionCheck(it.arg("id")) }
                            composable(
                                "player",
                                enterTransition = { slideInVertically { h -> h } },
                                exitTransition = { fadeOut(tween(160)) },
                                popExitTransition = { slideOutVertically { h -> h } },
                            ) {
                                PlayerScreen()
                            }
                            composable("captions") { CaptionScreen() }
                            composable("preferences") { PreferenceScreen() }
                            composable("preferences/playback") { PreferenceScreen(1) }
                            composable("preferences/network") { PreferenceScreen(3) }
                            composable("sync") { SyncScreen() }
                            composable("devices") { DevicesScreen() }
                            composable("security") { SecurityScreen() }
                            composable("records") { ExportRecords() }
                            composable("avatar") { AvatarScreen() }
                            composable("email") { EmailScreen() }
                            composable("notifications") { NotificationsScreen() }
                            HistoryTab.entries.forEach { tab ->
                                composable(tab.route) { HistoryScreen(tab) }
                            }
                            composable("activity/{id}") { ListeningScreen(it.arg("id")) }
                            composable("stats") { StatisticsScreen() }
                            composable("points") { PointsScreen() }
                            composable("feedback") { FeedbackScreen() }
                            composable("report/{source}/{id}") {
                                FeedbackScreen(it.arg("source"), it.arg("id"))
                            }
                            composable("servers") { ServersScreen() }
                            composable("about") { AboutScreen(vm, r) { r.back() } }
                        }
                    }
                }
            }
            if (jackets != null) JacketOverlay(jackets, route, current?.arguments?.getString("id"))
            CompositionLocalProvider(LocalSoundLight provides soundLight) {
                PlayerStage(motion, snackbar)
            }
        }
        LinkDestination()
        if (r.sheet != null) {
            val jacket = r.playerJacket
            if (jacket != null) PlayerTheme(jacket) { PlayerSheets() }
            else PlayerSheets()
        }
        vm.noteDraft
            ?.takeIf { it.owner == r.id }
            ?.let { draft ->
                ListeningNote(
                    draft.book.title,
                    draft.book.timeline?.chapter(draft.at)?.title,
                    draft.at,
                    "",
                    close = { vm.noteDraft = null },
                ) { text ->
                    r.vm.bookmarks.add(r.id, draft.book, draft.at, text)
                    r.vm.sync.sendSoon(r.connection)
                }
            }
        r.addToList?.let { AddToList(it) }
        r.shortcuts?.let { BookMenu(it) }
    }
}

private fun NavBackStackEntry.arg(key: String) = arguments?.getString(key).orEmpty()
