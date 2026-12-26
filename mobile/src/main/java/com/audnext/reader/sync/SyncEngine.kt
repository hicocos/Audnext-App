package com.audnext.reader.sync

import android.content.Context
import androidx.work.*
import com.audnext.reader.AudnextApplication
import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

data class SyncStatus(
    val owner: String = "",
    val busy: Boolean = false,
    val lastSuccess: Long? = null,
    val message: String? = null,
)

@Singleton
class SyncEngine
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val queue: Queue,
    private val bookmarks: BookmarkStore,
    private val skips: SkipStore,
    private val dao: ReaderDao,
) {
    private val mutex = Mutex()
    private val notBefore = mutableMapOf<String, Long>()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val status = MutableStateFlow(SyncStatus())

    fun schedule(owner: String, delaySeconds: Long = 0) {
        val task =
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(workDataOf("owner" to owner))
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("sync.$owner", ExistingWorkPolicy.KEEP, task)
    }

    suspend fun hasWork(owner: String) =
        dao.unsent(owner).isNotEmpty() ||
            dao.pendingMarks(owner).isNotEmpty() ||
            dao.finishes(owner).isNotEmpty() ||
            skips.hasPending(owner)

    suspend fun finished(connection: Connection, book: Book) {
        val layout = book.timeline ?: return
        val owner = connection.id
        mutex.withLock {
            val last = dao.last(owner, book.itemId) ?: return
            val branch = last.branch ?: return
            if (last.position() != layout.position(layout.durationMs)) return
            dao.put(
                FinishRow(
                    owner,
                    book.itemId,
                    layout.mediaVersionId,
                    layout.durationMs,
                    branch,
                    newId(),
                    revision = book.card?.completionRevision,
                )
            )
        }
        schedule(owner)
    }

    /** A manual choice in the detail screen supersedes any pending automatic finish. */
    suspend fun setCompleted(connection: Connection, id: String, change: CompleteRequest) =
        mutex.withLock {
            val saved = connection.reader.complete(id, change)
            dao.cancelFinish(connection.id, id)
            saved
        }

    private suspend fun uploadFinishes(connection: Connection) {
        val owner = connection.id
        val api = connection.reader
        for (pending in dao.finishes(owner)) {
            if (pending.error != null) continue
            val last = dao.last(owner, pending.bookId)
            // Never let an old offline finish hide a new listen or a conflict resolved elsewhere.
            if (
                last?.branch != pending.branch ||
                    last.position().bookMs != pending.duration ||
                    last.position().mediaVersionId != pending.version
            ) {
                dao.removeFinish(owner, pending.bookId, pending.commandId)
                continue
            }
            if (last.unconfirmed || dao.blocked(owner, pending.bookId) != null) continue
            try {
                val remote = api.progress(pending.bookId).position
                if (
                    remote?.mediaVersionId == pending.version && remote.bookMs == pending.duration
                ) {
                    val state = api.completion(pending.bookId)
                    if (!state.completed) {
                        val command =
                            if (pending.revision != null) pending
                            else pending.copy(revision = state.revision).also { dao.put(it) }
                        val expected = requireNotNull(command.revision)
                        if (expected != state.revision) {
                            dao.put(command.copy(error = "REVISION_MISMATCH"))
                            continue
                        }
                        api.complete(
                            pending.bookId,
                            CompleteRequest(true, expected),
                            command.commandId,
                        )
                    }
                }
                dao.removeFinish(owner, pending.bookId, pending.commandId)
            } catch (error: ApiFailure) {
                if (error.temporary || error.status == 401) throw error
                dao.put(pending.copy(error = error.code))
            }
        }
    }

    fun sendSoon(connection: Connection) {
        if (connection.localPaused) return
        schedule(connection.id, 30)
        background.launch { attempt { flush(connection) } }
    }

    suspend fun flush(connection: Connection): Boolean = mutex.withLock {
        if (connection.localPaused) return@withLock false
        val owner = connection.id
        val waitUntil = notBefore[owner] ?: 0L
        if (waitUntil > android.os.SystemClock.elapsedRealtime()) return@withLock false
        notBefore.remove(owner)
        val last = status.value.takeIf { it.owner == owner }?.lastSuccess
        status.value = SyncStatus(owner, true, last)
        var message: String? = null
        var retry = false
        try {
            var serverBusy = false
            val rows = dao.unsent(owner)
            for (current in rows) {
                if (current.needsClose) {
                    attempt {
                        connection.reader.close(current.session().sessionId)
                        queue.modify(owner, current.branch) { it.copy(needsClose = false) }
                    }
                        .onFailure {
                            if (it is ApiFailure && it.status in listOf(404, 410)) {
                                queue.modify(owner, current.branch) { row ->
                                    row.copy(needsClose = false)
                                }
                            } else {
                                message = it.explain()
                                if (it is IOException && (it !is ApiFailure || it.temporary))
                                    retry = true
                            }
                        }
                }
                if (current.expired()) continue
                try {
                    val api = connection.reader
                    if (current.conflict != null) {
                        if (!reconcile(api, current)) continue
                    }
                    var remaining = 40
                    while (remaining-- > 0) {
                        val (batch, recover) =
                            queue.batch(owner, current.branch, connection.syncBatch) ?: break
                        val receipt =
                            if (recover) recoverReceipt(api, current.bookId, batch) else null
                        val result =
                            receipt
                                ?: api.submit(
                                    batch.body.toRequestBody("application/json".toMediaType())
                                )
                        queue.accept(batch, result)
                        if (result.conflictId != null) break
                    }
                    if (remaining < 0) retry = true
                } catch (e: ApiFailure) {
                    message = e.explain()
                    queue.modify(owner, current.branch) { it.copy(error = e.code) }
                    if (e.temporary) retry = true
                    if (e.status == 401 || e.status == 429 || e.status == 503) {
                        serverBusy = true
                        e.retryAfterSeconds
                            ?.takeIf { it > 0 }
                            ?.let {
                                notBefore[owner] =
                                    android.os.SystemClock.elapsedRealtime() +
                                        it.coerceAtMost(86_400L) * 1_000L
                            }
                        break
                    }
                } catch (e: IOException) {
                    retry = true
                    serverBusy = true
                    message = e.explain()
                    break
                } catch (e: IllegalStateException) {
                    message = e.explain()
                    queue.modify(owner, current.branch) { it.copy(error = "RECEIPT_MISMATCH") }
                }
            }
            if (!serverBusy) {
                attempt { uploadFinishes(connection) }
                    .onFailure {
                        if (it is IOException) {
                            retry = true
                            serverBusy = true
                        }
                        message = it.explain()
                    }
            }
            if (!serverBusy) {
                attempt { bookmarks.upload(connection) }
                    .onFailure {
                        if (it is IOException) retry = true
                        message = it.explain()
                    }
            }
            if (!serverBusy) {
                attempt { skips.upload(connection) }
                    .onFailure {
                        if (it is IOException) retry = true
                        message = it.explain()
                    }
            }
            dao.prune(owner, System.currentTimeMillis() - TimeUnit.DAYS.toMillis(60))
        } finally {
            status.value =
                SyncStatus(
                    owner,
                    false,
                    if (message == null && !retry && currentCoroutineContext().isActive)
                        System.currentTimeMillis()
                    else last,
                    message,
                )
        }
        !retry
    }

    private suspend fun recoverReceipt(
        api: ReaderApi,
        item: String,
        batch: PendingBatch,
    ): BatchReceipt? {
        return try {
            api.receipt(batch.batchId)
        } catch (e: ApiFailure) {
            if (e.status != 404) throw e
            // A 404 may also hide an authorization change. Verify readability before replay.
            api.book(item)
            null
        }
    }

    private suspend fun reconcile(api: ReaderApi, row: BranchRow): Boolean {
        val conflict = api.conflict(requireNotNull(row.conflict))
        val resolution =
            conflict.resolution
                ?: run {
                    val raw = row.resolutionBody ?: return false
                    applyChoice(
                        api,
                        row.owner,
                        conflict,
                        json.decodeFromString(raw),
                        requireNotNull(row.resolutionKey),
                    )
                }
        queue.resolved(row.owner, row.branch, resolution)
        return true
    }

    private suspend fun applyChoice(
        api: ReaderApi,
        owner: String,
        conflict: Conflict,
        request: ResolveRequest,
        key: String,
    ): Resolution {
        try {
            return api.resolve(conflict.conflictId, request, key)
        } catch (e: ApiFailure) {
            if (e.code in setOf("REVISION_MISMATCH", "MEDIA_VERSION_CHANGED")) {
                queue.modify(owner, conflict.branchId) {
                    it.copy(resolutionKey = null, resolutionBody = null)
                }
            }
            throw e
        }
    }

    suspend fun resolve(
        connection: Connection,
        conflict: Conflict,
        choice: String,
        position: Position? = null,
    ) {
        mutex.withLock {
            val version = conflict.currentMediaVersionId ?: error("此书的音频暂不可用，请等待媒体准备完成")
            val request = ResolveRequest(conflict.current.revision, version, choice, position)
            val key = newId()
            val owner = connection.id
            queue.modify(owner, conflict.branchId) {
                it.copy(resolutionBody = json.encodeToString(request), resolutionKey = key)
            }
            schedule(owner)
            val result = applyChoice(connection.reader, owner, conflict, request, key)
            queue.resolved(owner, conflict.branchId, result)
        }
        sendSoon(connection)
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val owner = inputData.getString("owner") ?: return Result.failure()
        val app = applicationContext as AudnextApplication
        val connection = app.accounts.get(owner) ?: return Result.success()
        if (connection.localPaused) return Result.success()
        return attempt { app.sync.flush(connection) }
            .fold(
                { if (it) Result.success() else Result.retry() },
                { Result.retry() },
            )
    }
}
