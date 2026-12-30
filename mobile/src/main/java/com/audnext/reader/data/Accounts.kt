package com.audnext.reader.data

import android.content.Context
import android.net.Network
import android.os.Build
import coil.ImageLoader
import coil.disk.DiskCache
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.ImageResult
import com.audnext.reader.artwork.PlaybackCovers
import com.audnext.reader.core.digest
import com.audnext.reader.domain.Account
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Site
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient

// Coil 2 can start a second network fetch if a tile becomes visible during prefetch.
// Wait only for the identical thumbnail on this connection, then use Coil's normal caches.
private class ThumbnailRequests : Interceptor {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String
        if (url == null || !url.endsWith("/240")) return chain.proceed(chain.request)
        val done = CompletableDeferred<Unit>()
        while (true) {
            val first = pending.putIfAbsent(url, done) ?: break
            first.await()
        }
        try {
            return chain.proceed(chain.request)
        } finally {
            pending.remove(url, done)
            done.complete(Unit)
        }
    }
}

/** A public site announcement is separate from server-managed inbox messages. */
internal data class SiteAnnouncement(
    val text: String = "",
    val loading: Boolean = false,
    val error: String? = null,
) {
    val id = text.trim().takeIf { it.isNotEmpty() }?.digest()

    fun isNew(read: String?) = id != null && id != read
}

class Connection
internal constructor(
    private val context: Context,
    val profile: Profile,
    private val credentials: Credentials,
    val public: PublicApi,
    connectivity: Connectivity,
) {
    val id = profile.id
    val site = profile.siteUrl
    internal val homeCache = HomeCache(context.cacheDir, id)
    internal val bookDetails = BookDetailCache(context.cacheDir, id)
    private val metered = connectivity.metered
    internal val downloadAccess = DownloadAccess()
    internal val trackEdits = FavoriteEdits()
    val status = MutableStateFlow<Account?>(null)
    val rules = MutableStateFlow(profile.site)
    private val siteLock = Mutex()
    private val currentAnnouncement = MutableStateFlow(SiteAnnouncement(loading = true))
    internal val announcement = currentAnnouncement.asStateFlow()
    internal val localHttp = connectivity.localSite(site)
    val network: StateFlow<Network?> = localHttp?.network ?: connectivity.network
    val localPaused get() = localHttp != null && network.value == null
    val http = http(site, profile.ca, credentials, localHttp)
    val reader = endpoints<ReaderApi>(site, http)
    val images =
        ImageLoader.Builder(context)
            .okHttpClient(http)
            .components { add(ThumbnailRequests()) }
            .respectCacheHeaders(false)
            .diskCache {
                DiskCache.Builder()
                    .directory(File(context.cacheDir, "covers/$id"))
                    .maxSizeBytes(80L * 1024 * 1024)
                    .build()
            }
            .build()
    internal val playbackCovers = PlaybackCovers(site, images, http)
    @Volatile var syncBatch = 1
    // All book, session, download and media requests use the same site login.
    val media = PlaybackEndpoint(site, http, reader)

    internal fun coverUrl(path: String, large: Boolean) =
        resourceUrl(site, path + if (large) "/480" else "/240")

    // On metered connections and for large covers only the visible image can fetch a miss.
    internal suspend fun warmCover(path: String, large: Boolean, prefetch: Boolean = false) {
        attempt {
            val fetch = prefetch && !large && network.value != null && !metered.value
            images.execute(
                ImageRequest.Builder(context)
                    .data(coverUrl(path, large))
                    // Preloaded thumbnails must also be usable by the software cover lens.
                    .allowHardware(false)
                    .size(if (large) 480 else 240)
                    .networkCachePolicy(if (fetch) CachePolicy.ENABLED else CachePolicy.DISABLED)
                    .build()
            )
        }
    }

    suspend fun refreshAccount() {
        val value = reader.me()
        syncBatch = value.limits.syncBatch.coerceIn(1, 100)
        status.value = value
    }

    // A restored profile holds the rules from login. Do not show a potentially withdrawn
    // announcement until the site has confirmed its text for this connection.
    suspend fun refreshSite(): Site = siteLock.withLock {
        val previous = currentAnnouncement.value
        currentAnnouncement.value = previous.copy(loading = true, error = null)
        try {
            public.site().also {
                rules.value = it
                currentAnnouncement.value = SiteAnnouncement(it.announcement.trim())
            }
        } catch (cancelled: CancellationException) {
            currentAnnouncement.value = previous.copy(loading = false)
            throw cancelled
        } catch (failure: Exception) {
            currentAnnouncement.value = previous.copy(loading = false, error = failure.explain())
            throw failure
        }
    }

    suspend fun detail(id: String): Book {
        val request = downloadAccess.epoch
        val book =
            try {
                reader.book(id)
            } catch (failure: ApiFailure) {
                if (!failure.temporary) {
                    downloadAccess.revoke(id, request)
                    bookDetails.remove(id)
                }
                throw failure
            }
        check(book.itemId == id) { "书目信息已变化，请重新打开" }
        downloadAccess.record(rules.value, book, request)
        return if (book.permissions?.play == false && rules.value.webPlayback == false)
            book.copy(playbackProblem = "站点暂未开放在线播放，请联系站点管理员")
        else book
    }

    internal suspend fun dispose() {
        downloadAccess.clear()
        credentials.invalidate()
        homeCache.close()
        playbackCovers.clear()
        images.shutdown()
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
        bookDetails.close()
    }
}

data class PlaybackEndpoint(
    val origin: String,
    val client: OkHttpClient,
    val api: ReaderApi,
)

// Never fall back to the first remembered site when there is no selected account.
internal fun selectedSite(profiles: List<Profile>, id: String?): Profile? =
    if (id.isNullOrBlank()) null else profiles.singleOrNull { it.id == id }

@Singleton
class Accounts
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    val vault: Vault,
    private val connectivity: Connectivity,
) {
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val sessions = MutableStateFlow<Connection?>(null)
    val current = sessions.asStateFlow()
    val ready = MutableStateFlow(false)
    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    @Volatile
    var previousLogin: Profile? = null
        private set

    init {
        work.launch { restore() }
    }

    private suspend fun restore() = mutex.withLock {
        try {
            profiles.value = vault.profiles()
            val id = vault.activeId()
            // A stale selection (including the former local-only mode) cannot open a library.
            // Preserve saved sites and their records until the reader selects one explicitly.
            val profile =
                selectedSite(profiles.value, id)
                    ?: run {
                        if (id != null) vault.deactivate()
                        return
                    }
            if (vault.needsSiteSignIn(profile.id)) {
                previousLogin = profile
                return
            }
            val tokens = vault.load(profile.id)
            if (tokens == null) {
                vault.forgetLogin(profile.id)
                return
            }
            try {
                attach(profile, tokens)
            } catch (_: Exception) {
                // Keep other profiles usable if a custom site CA has expired or become unreadable.
                vault.deactivate()
            }
        } finally {
            ready.value = true
        }
    }

    suspend fun get(id: String): Connection? {
        ready.first { it }
        return current.value?.takeIf { it.id == id }
    }

    internal fun siteApi(origin: String, ca: String?) =
        publicApi(origin, ca, connectivity.localSite(origin))

    private suspend fun attach(profile: Profile, tokens: Tokens, newLogin: Boolean = false) {
        check(tokens.matchesSite(profile.siteUrl))
        val public = siteApi(profile.siteUrl, profile.ca)
        lateinit var credentials: Credentials
        credentials =
            Credentials(tokens, profile.id, profile.siteUrl, vault, public) {
                work.launch {
                    mutex.withLock {
                        if (current.value?.id == profile.id && !vault.hasLogin(profile.id)) detach()
                    }
                }
            }
        val connection = Connection(context, profile, credentials, public, connectivity)
        sessions.value?.dispose()
        if (newLogin) {
            connection.homeCache.clear()
            BookDetailCache.clear(context.cacheDir, profile.id)
        }
        previousLogin = null
        sessions.value = connection
        profiles.value = vault.profiles()
        if (connection.localHttp == null) {
            work.launch { attempt { connection.refreshAccount() } }
            work.launch { attempt { connection.refreshSite() } }
        }
    }

    private suspend fun detach() {
        sessions.value?.dispose()
        sessions.value = null
        profiles.value = vault.profiles()
    }

    suspend fun login(
        origin: String,
        site: Site,
        ca: String?,
        username: String,
        password: String,
        code: String?,
        proof: JsonObject? = null,
        freshDevice: Boolean = false,
    ) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val host = normalizeOrigin(origin)
                val matching = vault.profiles().filter { it.siteUrl == host }
                val old =
                    matching.find { it.username == username.trim() }
                        ?: matching.singleOrNull {
                            it.username.equals(username.trim(), ignoreCase = true)
                        }
                val request =
                    Login(
                        username.trim(),
                        password,
                        "Android · ${Build.MANUFACTURER} ${Build.MODEL}".take(128),
                        if (freshDevice) null else old?.deviceId ?: vault.savedDeviceId(host, username),
                        code?.let { mapOf("code" to telegramBindingCode(it)) },
                        proof,
                    )
                val auth = siteApi(host, ca).login(host, request).siteCredentials(host)
                val prior = old?.takeIf {
                    it.userId == auth.userId && it.deviceId == auth.device.deviceId
                }
                val profile =
                    prior?.copy(site = site, ca = ca)
                        ?: Profile(
                            host,
                            site,
                            username.trim(),
                            auth.device.deviceId,
                            auth.userId,
                            ca,
                        )
                vault.activate(profile, auth)
                attach(profile, auth, newLogin = true)
            }
        }

    suspend fun switchTo(profile: Profile) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val tokens =
                    vault.load(profile.id)
                        ?: run {
                            vault.forgetLogin(profile.id)
                            profiles.value = vault.profiles()
                            error("请重新登录该账号")
                        }
                current.value?.let { idleBeforeSwitch(it) }
                vault.activate(profile, tokens)
                attach(profile, tokens)
            }
        }

    suspend fun invalidate(connection: Connection) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (current.value === connection) {
                    vault.forgetLogin(connection.id)
                    detach()
                }
            }
        }

    private suspend fun idleBeforeSwitch(connection: Connection) {
        if (connection.network.value != null && connection.rules.value.presenceState)
            kotlinx.coroutines.withTimeoutOrNull(1_200L) {
                attempt { connection.reader.presence(PresenceState.Idle.wire) }
            }
    }

    private suspend fun logout(connection: Connection) {
        if (connection.network.value != null)
            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                attempt { connection.reader.logout() }
            }
    }

    suspend fun removeProfile(id: String) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val profile = selectedSite(profiles.value, id) ?: return@withLock
                val active = current.value?.takeIf { it.id == id }
                if (active != null) logout(active)
                vault.removeProfile(profile)
                if (previousLogin?.id == id) previousLogin = null
                if (active != null) detach()
                else {
                    HomeCache(context.cacheDir, id).clear()
                    BookDetailCache.clear(context.cacheDir, id)
                    profiles.value = vault.profiles()
                }
                if (profiles.value.none { it.siteUrl == profile.siteUrl })
                    connectivity.forgetSite(profile.siteUrl)
            }
        }

    suspend fun signOut(keepSession: Boolean = false) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                current.value?.let { connection ->
                    if (keepSession) {
                        idleBeforeSwitch(connection)
                        vault.deactivate()
                    } else {
                        logout(connection)
                        vault.forgetLogin(connection.id)
                    }
                }
                detach()
            }
        }
}
