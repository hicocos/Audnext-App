package com.audnext.reader.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.room.withTransaction
import androidx.work.*
import com.audnext.reader.AudnextApplication
import com.audnext.reader.MainActivity
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.SessionApi
import com.audnext.reader.sync.compactBook
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class Downloads
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: ReaderDao,
    private val db: ReaderDb,
    private val sessions: SessionApi,
    private val settings: Settings,
    private val sync: com.audnext.reader.sync.SyncEngine,
    private val marks: com.audnext.reader.sync.BookmarkStore,
    val storage: OfflineStorage,
) {
    private val work
        get() = WorkManager.getInstance(context)

    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun name(owner: String, item: String) = "download.$owner.$item"

    private fun lock(row: DownloadRow) = locks.getOrPut(name(row.owner, row.bookId)) { Mutex() }

    private val networkSlot = Mutex()

    private suspend fun schedule(row: DownloadRow, policy: ExistingWorkPolicy) {
        val wifi = settings.forUser(row.owner).first().wifiOnly
        val request =
            OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf("owner" to row.owner, "item" to row.bookId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(
                            if (wifi) NetworkType.UNMETERED else NetworkType.CONNECTED
                        )
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("offline.${row.owner}")
                .build()
        work.enqueueUniqueWork(name(row.owner, row.bookId), policy, request)
    }

    // Only the head of the durable queue needs a WorkManager job. A large collection must not
    // occupy every JobScheduler slot with workers waiting on the same transfer mutex.
    suspend fun scheduleNext(owner: String, exceptBook: String? = null, replace: Boolean = false) {
        val next = dao.nextDownload(owner, exceptBook) ?: return
        schedule(next, if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP)
    }

    fun suspendAccount(owner: String) {
        work.cancelAllWorkByTag("offline.$owner")
    }

    suspend fun applyNetworkPreference(owner: String, wifiOnly: Boolean) {
        settings.set(owner) { it.copy(wifiOnly = wifiOnly) }
        suspendAccount(owner)
        scheduleNext(owner, replace = true)
    }

    suspend fun pauseAll(owner: String) {
        dao.pauseDownloads(owner)
        suspendAccount(owner)
    }

    suspend fun resumeAll(owner: String) {
        dao.continueDownloads(owner)
        scheduleNext(owner)
    }

    suspend fun resumeWaiting(connection: Connection) = scheduleNext(connection.id)

    suspend fun start(connection: Connection, book: Book) {
        check(connection.downloadAccess.permits(connection.rules.value, book)) { "当前书籍没有下载权限" }
        val version = book.mediaVersionId ?: error("此书没有可下载的音频")
        val old = dao.download(connection.id, book.itemId)
        check(old == null || old.version == version) { "本地保留着旧版音频，请先移除旧版" }
        val row = old ?: DownloadRow(connection.id, book.itemId, version, compactBook(book))
        restart(row, book)
    }

    /**
     * Persist a batch before requesting any metadata. Even if the screen closes, WorkManager can
     * resolve each exact version under the current download policy. An empty version denotes a
     * queue entry only. No file operation is allowed until the version is pinned.
     */
    suspend fun enqueueList(connection: Connection, entries: List<Entry>): Int =
        withContext(Dispatchers.IO) {
            check(connection.rules.value.downloadChannelOpen) { "站点未开放下载" }
            val now = System.currentTimeMillis()
            val rows = db.withTransaction {
                entries
                    .distinctBy { it.itemId }
                    .mapIndexedNotNull { index, entry ->
                        if (
                            entry.itemId !in connection.downloadAccess.grants.value ||
                                entry.preview?.hasAudio == false ||
                                dao.download(connection.id, entry.itemId) != null
                        )
                            return@mapIndexedNotNull null
                        DownloadRow(
                                connection.id,
                                entry.itemId,
                                "",
                                compactBook(entry.book()),
                                addedAt = now + index,
                            )
                            .also { dao.put(it) }
                    }
            }
            if (rows.isNotEmpty()) scheduleNext(connection.id)
            rows.size
        }

    suspend fun restart(row: DownloadRow, details: Book? = null) {
        lock(row).withLock {
            val saved = dao.download(row.owner, row.bookId)
            if (saved != null && saved.status in activeStates) return@withLock
            val next = (saved ?: row).copy(status = DownloadRow.QUEUED, message = "")
            if (details != null)
                withContext(Dispatchers.IO) {
                    storage.saveDetails(next, details)
                }
            dao.put(next)
            scheduleNext(row.owner)
        }
    }

    suspend fun pause(row: DownloadRow) {
        work.cancelUniqueWork(name(row.owner, row.bookId))
        db.withTransaction {
            val current = dao.download(row.owner, row.bookId) ?: return@withTransaction
            if (current.status in activeStates)
                dao.put(current.copy(status = DownloadRow.PAUSED, message = ""))
        }
        scheduleNext(row.owner)
    }

    suspend fun remove(connection: Connection, row: DownloadRow) =
        withContext(Dispatchers.IO) {
            check(connection.id == row.owner)
            pause(row)
            val removed =
                lock(row).withLock {
                    val latest = dao.download(row.owner, row.bookId) ?: return@withContext
                    if (latest.version.isNotBlank()) storage.remove(latest)
                    dao.remove(row.owner, row.bookId)
                    latest
                }
            if (removed.version.isNotBlank()) {
                withTimeoutOrNull(3500) {
                    attempt { connection.reader.releaseDownload(removed.version) }
                }
            }
            Unit
        }

    suspend fun verifiedTrack(copy: OfflineCopy, trackId: String): java.io.File {
        return try {
            storage.verifiedFile(copy, trackId)
        } catch (e: DamagedTrack) {
            db.withTransaction {
                val row = dao.download(copy.row.owner, copy.row.bookId) ?: return@withTransaction
                if (row.version == copy.row.version && row.status == DownloadRow.READY) {
                    dao.put(row.copy(status = DownloadRow.FAILED, message = "本机音轨缺失或已损坏，重试会保留完整文件"))
                }
            }
            throw e
        }
    }

    /** One active transfer at a time, including after WorkManager restarts. */
    suspend fun run(
        connection: Connection,
        item: String,
        retry: Int,
        progress: suspend (DownloadRow) -> Unit,
    ): Boolean =
        withContext(Dispatchers.IO) {
            networkSlot.withLock {
                val task = dao.download(connection.id, item) ?: return@withContext true
                lock(task).withLock {
                    val original = dao.download(connection.id, item) ?: return@withContext true
                    if (original.status !in activeStates) return@withContext true
                    var row = original
                    try {
                        suspend fun update(value: DownloadRow) {
                            currentCoroutineContext().ensureActive()
                            db.withTransaction {
                                if (dao.download(row.owner, item)?.status !in activeStates)
                                    throw CancellationException()
                                row = value
                                dao.put(row)
                            }
                        }
                        update(row.copy(status = DownloadRow.RUNNING, message = "正在读取下载清单"))
                        progress(row)
                        val endpoint = connection.media
                        val book = connection.detail(item)
                        check(connection.downloadAccess.permits(connection.rules.value, book)) {
                            "此账号暂时没有该书的下载权限"
                        }
                        val version = requireNotNull(book.mediaVersionId)
                        check(row.version.isBlank() || row.version == version) { "音频版本已变更，请重新下载" }
                        if (row.version.isBlank())
                            update(row.copy(version = version, bookData = compactBook(book)))
                        storage.saveDetails(row, book)
                        val manifest = endpoint.api.manifest(item, row.version)
                        storage.save(row, manifest)
                        val now = System.currentTimeMillis()
                        val total =
                            manifest.files.fold(0L) { bytes, file ->
                                Math.addExact(bytes, file.lengthBytes)
                            }
                        storage.reserve(row, manifest.files)
                        update(
                            row.copy(
                                total = total,
                                bytes = row.bytes.coerceAtMost(total),
                                count = manifest.files.size,
                                done = row.done.coerceAtMost(manifest.files.size),
                                checkedAt = now,
                                validUntil =
                                    minOf(
                                        manifest.offlineValidUntil.epochMillis(),
                                        now + TimeUnit.DAYS.toMillis(30),
                                    ),
                                message = "",
                            )
                        )
                        var lastUpdate = SystemClock.elapsedRealtime()
                        var received = 0L
                        var speed = 0L
                        var saved = 0L
                        for ((i, entry) in manifest.files.withIndex()) {
                            suspend fun checkpoint(bytes: Long, count: Int) {
                                val time = SystemClock.elapsedRealtime()
                                val elapsed = time - lastUpdate
                                if (elapsed >= 1000L) {
                                    // A resumed offset and locally verified tracks are not network
                                    // throughput.
                                    val instant = received * 1_000L / elapsed
                                    speed = if (speed == 0L) instant else (speed * 3L + instant) / 4
                                    val remaining = (total - bytes).coerceAtLeast(0)
                                    val message =
                                        when {
                                            instant == 0L -> "正在检查本机音轨"
                                            speed < 1024 -> "正在接收音频"
                                            else ->
                                                "${sizeText(speed)}/秒 · 预计剩余 ${clock(remaining / speed * 1_000L)}"
                                        }
                                    update(row.copy(bytes = bytes, done = count, message = message))
                                    progress(row)
                                    lastUpdate = time
                                    received = 0L
                                }
                            }
                            storage.transfer(row, endpoint, entry) { offset, count ->
                                received += count
                                checkpoint(saved + offset, i)
                            }
                            saved += entry.lengthBytes
                            checkpoint(saved, i + 1)
                        }
                        update(row.copy(done = row.count, bytes = total, message = "准备离线进度"))
                        // Missing optional artwork or bookmarks must never invalidate verified
                        // audio.
                        supervisorScope {
                            launch {
                                withTimeoutOrNull(5000) {
                                    attempt { marks.refresh(connection, row.book()) }
                                }
                            }
                            launch {
                                withTimeoutOrNull(5000) {
                                    attempt { storage.storeCover(connection, row) }
                                }
                            }
                        }
                        val branch =
                            row.branch?.let {
                                dao.branch(row.owner, it)?.takeIf(BranchRow::canContinue)?.branch
                            } ?: attempt { openBranch(connection, row) }.getOrNull()
                        update(
                            row.copy(
                                status = DownloadRow.READY,
                                branch = branch,
                                message = if (branch != null) "" else "本机可听，连接站点后重试同步",
                            )
                        )
                        true
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) {
                            db.withTransaction {
                                val latest = dao.download(row.owner, item)
                                if (latest?.status == DownloadRow.RUNNING)
                                    dao.put(
                                        latest.copy(
                                            status = DownloadRow.QUEUED,
                                            message = "下载已中断，等待条件恢复",
                                        )
                                    )
                            }
                        }
                        throw e
                    } catch (e: Exception) {
                        val again =
                            connection.localPaused || retry < 5 &&
                                when (e) {
                                    is ApiFailure -> e.temporary || e.code == "DOWNLOAD_NOT_READY"
                                    else -> e is IOException
                                }
                        val state =
                            when {
                                again -> DownloadRow.QUEUED
                                e is ApiFailure && e.status in listOf(401, 403, 404) ->
                                    DownloadRow.DENIED
                                else -> DownloadRow.FAILED
                            }
                        db.withTransaction {
                            if (dao.download(row.owner, item)?.status in activeStates)
                                dao.put(row.copy(status = state, message = e.explain()))
                        }
                        !again
                    }
                }
            }
        }

    private suspend fun openBranch(connection: Connection, row: DownloadRow): String {
        val request = CreateSession(connection.profile.deviceId, row.bookId, row.version)
        return sessions.create(connection, request, offline = true).session.branchId
    }

    /** Recheck permission when connected. A transient outage never extends a cached license. */
    suspend fun open(connection: Connection, original: DownloadRow): OfflineCopy =
        withContext(Dispatchers.IO) {
            check(original.owner == connection.id)
            lock(original).withLock {
                var row = dao.download(connection.id, original.bookId) ?: error("离线文件已移除")
                check(row.status == DownloadRow.READY) { "请先完成下载" }
                if (connection.network.value == null) return@withLock storage.open(row)
                var confirmed: Position? = null
                val remote =
                    withTimeoutOrNull(if (row.valid()) 2300L else 10000L) {
                        attempt { connection.reader.manifest(row.bookId, row.version) }
                    }
                val error = remote?.exceptionOrNull()
                if (error is ApiFailure && error.status in listOf(401, 403, 404)) {
                    dao.put(row.copy(status = DownloadRow.DENIED, message = "下载授权失效，请重新验证"))
                    throw error
                }
                remote?.getOrNull()?.let { manifest ->
                    manifest.validate(row.bookId, row.version)
                    val saved = storage.snapshot(row) ?: error("离线清单缺失")
                    check(manifest.compatibleWith(saved)) { "音频版本或文件已变更，请重新下载" }
                    val now = System.currentTimeMillis()
                    row =
                        row.copy(
                            checkedAt = now,
                            validUntil =
                                minOf(
                                    manifest.offlineValidUntil.epochMillis(),
                                    now + TimeUnit.DAYS.toMillis(30),
                                ),
                        )
                    dao.put(row)
                    val last = dao.last(row.owner, row.bookId)
                    if (last?.unconfirmed == true && last.branch != null) {
                        withTimeoutOrNull(2400L) { attempt { sync.flush(connection) } }
                    }
                    val current = dao.last(row.owner, row.bookId)
                    val branch = row.branch?.let { dao.branch(row.owner, it) }
                    val progress =
                        if (current?.unconfirmed != true) {
                            withTimeoutOrNull(2000L) {
                                attempt { connection.reader.progress(row.bookId) }.getOrNull()
                            }
                        } else null
                    confirmed = progress?.position?.takeIf { it.mediaVersionId == row.version }
                    val staleBase = progress != null && progress.revision != branch?.baseRevision
                    if (
                        (branch?.canContinue() != true || staleBase) &&
                            dao.blocked(row.owner, row.bookId) == null &&
                            (current?.unconfirmed != true || current.branch == null)
                    ) {
                        attempt { openBranch(connection, row) }
                            .onSuccess {
                                row = row.copy(branch = it, message = "")
                                dao.put(row)
                            }
                    }
                }
                storage.open(row).copy(serverPosition = confirmed)
            }
        }

    /** Refresh the currently playing local copy without changing its position or branch. */
    suspend fun checkPermission(connection: Connection, copy: OfflineCopy): DownloadRow =
        refreshLicense(connection, copy.row)

    /** Refresh the manifest and expiry without requesting a playback slot or copying any audio. */
    suspend fun refreshLicense(connection: Connection, original: DownloadRow): DownloadRow =
        withContext(Dispatchers.IO) {
            require(connection.id == original.owner)
            lock(original).withLock {
                val row = dao.download(connection.id, original.bookId) ?: error("离线副本已移除")
                check(row.status == DownloadRow.READY && row.version == original.version) {
                    "离线副本已停用"
                }
                val saved = storage.snapshot(row) ?: error("未找到离线清单，请重新下载")
                try {
                    val remote = connection.reader.manifest(row.bookId, row.version)
                    remote.validate(row.bookId, row.version)
                    check(remote.compatibleWith(saved)) { "音频版本或文件已变更，请重新下载" }
                    val now = System.currentTimeMillis()
                    row.copy(
                            checkedAt = now,
                            validUntil =
                                minOf(
                                    remote.offlineValidUntil.epochMillis(),
                                    now + TimeUnit.DAYS.toMillis(30),
                                ),
                        )
                        .also { dao.put(it) }
                } catch (e: ApiFailure) {
                    if (e.status in listOf(401, 403, 404) && e.code != "LOCAL_SIGN_IN")
                        dao.put(row.copy(status = DownloadRow.DENIED, message = "下载授权已变更，请联网确认"))
                    throw e
                }
            }
        }

    private companion object {
        val activeStates = setOf(DownloadRow.QUEUED, DownloadRow.RUNNING)
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    private val app
        get() = applicationContext as AudnextApplication

    private val owner
        get() = inputData.getString("owner")

    private val item
        get() = inputData.getString("item")

    override suspend fun doWork(): Result {
        val connection = owner?.let { app.accounts.get(it) } ?: return Result.success()
        if (connection.localPaused) return Result.success()
        val book = item ?: return Result.failure()
        var promoted = false
        var foregroundAllowed = true
        val started = SystemClock.elapsedRealtime()
        val finished =
            app.downloads.run(connection, book, runAttemptCount) { row ->
                if (foregroundAllowed) {
                    try {
                        setForeground(info(row))
                        promoted = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IllegalStateException) {
                        // A job resumed in the background can be denied foreground promotion.
                        // Keep that invocation inside WorkManager's normal execution budget.
                        foregroundAllowed = false
                    }
                }
                if (!promoted && SystemClock.elapsedRealtime() - started > 8 * 60_000L)
                    throw IOException("Background transfer checkpoint")
            }
        if (app.accounts.current.value === connection && !connection.localPaused) {
            app.downloads.scheduleNext(connection.id, exceptBook = book)
        }
        return if (finished) Result.success() else Result.retry()
    }

    private fun info(row: DownloadRow): ForegroundInfo {
        val channel = "downloads"
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(channel, "离线下载", NotificationManager.IMPORTANCE_LOW)
        )
        val open =
            PendingIntent.getActivity(
                applicationContext,
                12,
                Intent(applicationContext, MainActivity::class.java)
                    .setAction("com.audnext.reader.DOWNLOADS"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val pause =
            PendingIntent.getBroadcast(
                applicationContext,
                row.bookId.hashCode(),
                Intent(applicationContext, PauseDownload::class.java)
                    .putExtra("owner", row.owner)
                    .putExtra("book", row.bookId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat.Builder(applicationContext, channel)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(row.book().title)
                .setContentText(
                    row.message.ifBlank { "下载中 · ${sizeText(row.bytes)} / ${sizeText(row.total)}" }
                )
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(R.drawable.ic_pause, "暂停下载", pause)
                .setProgress(1000, (fraction(row.bytes, row.total) * 1000).toInt(), row.total <= 0)
                .build()
        return if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(207, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(207, notification)
    }
}

class PauseDownload : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val owner = intent.getStringExtra("owner") ?: return
        val book = intent.getStringExtra("book") ?: return
        val pending = goAsync()
        val app = context.applicationContext as AudnextApplication
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.dao.download(owner, book)?.let { app.downloads.pause(it) }
            } finally {
                pending.finish()
            }
        }
    }
}
