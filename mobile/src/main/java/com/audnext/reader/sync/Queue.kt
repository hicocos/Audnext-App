package com.audnext.reader.sync

import androidx.room.withTransaction
import com.audnext.reader.core.canonicalBody
import com.audnext.reader.core.digest
import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.encodeToString

data class EventPoint(val action: String, val position: Position, val listenedMs: Long? = null)

fun Batch.verify(receipt: BatchReceipt, raw: String) {
    check(
        receipt.durable &&
            receipt.batchId == batchId &&
            receipt.branchId == branchId &&
            receipt.requestSha256 == raw.digest() &&
            receipt.baseRevision == baseRevision &&
            receipt.eventIds == events.map { it.eventId } &&
            receipt.acceptedThroughSequence == events.last().sequence &&
            when (receipt.outcome) {
                "applied",
                "history_only" -> receipt.nextBaseRevision != null
                "conflict_pending" -> receipt.conflictId != null
                else -> false
            }
    ) {
        "同步回执校验失败，记录已保留"
    }
}

internal fun compactBook(book: Book): String =
    json.encodeToString(book.copy(timeline = null, description = null, aliases = emptyList(), tags = emptyList()))

@Singleton
class Queue @Inject constructor(private val db: ReaderDb, private val dao: ReaderDao) {
    suspend fun open(owner: String, session: Session): BranchRow = db.withTransaction {
        dao.branch(owner, session.branchId)
            ?: BranchRow(
                    owner,
                    session.branchId,
                    session.itemId,
                    json.encodeToString(session),
                    json.encodeToString(session.startPosition),
                    session.initialBaseRevision,
                    mode = session.branchMode,
                )
                .also { dao.put(it) }
    }

    /**
     * Position and events commit together. Re-read the branch inside the transaction so a racing receipt can never
     * reset the next sequence or erase events appended during a request.
     */
    suspend fun record(
        owner: String,
        book: Book,
        branch: String?,
        points: List<EventPoint>,
        recordedAt: Long = System.currentTimeMillis(),
    ) {
        if (points.isEmpty()) return
        db.withTransaction {
            val history = db.history()
            val listened =
                points
                    .filter { it.action == "listen" }
                    .sumOf { it.listenedMs?.takeIf { ms -> ms in 1..120_000L } ?: 0L }
            if (listened > 0L) {
                for ((day, elapsed) in listeningDays(recordedAt, listened)) {
                    history.seedDay(DailyListen(owner, day, book.itemId, 0L))
                    history.addTime(owner, book.itemId, day, elapsed)
                }
            }
            val row = branch?.let { dao.branch(owner, it) }
            val session = row?.session()
            var last = row?.position()
            val time = Instant.now().toString()
            var sent = false
            if (
                row != null &&
                    session != null &&
                    session.syncDeadlineMillis > System.currentTimeMillis() &&
                    !row.expired()
            ) {
                var seq = row.nextSequence
                for (point in points) {
                    val listen =
                        point.action == "listen" &&
                            last != null &&
                            point.position.bookMs > last.bookMs &&
                            point.listenedMs != null &&
                            point.listenedMs in 1L..120000L
                    val event =
                        ListenEvent(
                            newId(),
                            session.deviceId,
                            session.sessionId,
                            seq,
                            session.itemId,
                            session.mediaVersionId,
                            point.position,
                            time,
                            if (listen) "listen" else if (point.action == "listen") "seek" else point.action,
                            if (listen) last else null,
                            if (listen) point.listenedMs else null,
                        )
                    dao.add(EventRow(owner, row.branch, seq++, json.encodeToString(event)))
                    last = point.position
                }
                dao.put(
                    row.copy(
                        nextSequence = seq,
                        positionData = json.encodeToString(points.last().position),
                        touchedAt = System.currentTimeMillis(),
                    )
                )
                sent = true
            }
            if (row?.mode != "history_only") {
                dao.put(
                    RecentRow(
                        owner,
                        book.itemId,
                        compactBook(book),
                        json.encodeToString(points.last().position),
                        branch.takeIf { sent },
                        unconfirmed = true,
                    )
                )
            }
        }
    }

    suspend fun batch(owner: String, branch: String, limit: Int): Pair<PendingBatch, Boolean>? = db.withTransaction {
        val row = dao.branch(owner, branch) ?: return@withTransaction null
        if (row.conflict != null || row.expired()) return@withTransaction null
        val original = dao.batch(owner, branch)
        if (original != null) return@withTransaction original to true
        val events =
            dao.events(owner, branch, limit.coerceIn(1, 40)).map { json.decodeFromString<ListenEvent>(it.body) }
        if (events.isEmpty()) return@withTransaction null
        val batch = Batch(newId(), branch, row.baseRevision, events)
        val pending = PendingBatch(owner, branch, batch.batchId, canonicalBody(batch))
        dao.add(pending)
        pending to false
    }

    suspend fun accept(pending: PendingBatch, receipt: BatchReceipt) {
        val batch = json.decodeFromString<Batch>(pending.body)
        batch.verify(receipt, pending.body)
        val owner = pending.owner
        val branch = pending.branch
        db.withTransaction {
            val current = dao.branch(owner, branch) ?: error("本地同步分支丢失")
            check(dao.batch(owner, branch)?.batchId == pending.batchId)
            dao.put(
                current.copy(
                    baseRevision = receipt.nextBaseRevision ?: current.baseRevision,
                    conflict = receipt.conflictId,
                    mode = if (receipt.outcome == "history_only") "history_only" else current.mode,
                    error = null,
                    lastReceipt = json.encodeToString(receipt),
                )
            )
            dao.acknowledge(owner, branch, receipt.acceptedThroughSequence)
            dao.removeBatch(owner, branch)
            if (receipt.conflictId == null && current.nextSequence == receipt.acceptedThroughSequence + 1) {
                dao.confirmed(owner, branch)
            }
        }
    }

    suspend fun modify(owner: String, branch: String, change: (BranchRow) -> BranchRow) {
        db.withTransaction { dao.branch(owner, branch)?.let { dao.put(change(it)) } }
    }

    suspend fun resolved(owner: String, branch: String, result: Resolution) = db.withTransaction {
        val row = dao.branch(owner, branch) ?: return@withTransaction
        dao.put(
            row.copy(
                conflict = null,
                resolutionBody = null,
                resolutionKey = null,
                error = null,
                mode = result.branchMode,
                baseRevision = result.nextBaseRevision,
            )
        )
        val last = dao.last(owner, row.bookId)
        if (last?.branch == branch) {
            val chosen = result.progress.position
            if (result.branchMode == "history_only") {
                if (chosen == null) dao.clearResume(owner, branch)
                else dao.put(last.copy(positionData = json.encodeToString(chosen), unconfirmed = false, branch = null))
            } else if (dao.events(owner, branch, 1).isEmpty()) dao.confirmed(owner, branch)
        }
    }
}
