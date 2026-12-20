package com.audnext.reader.data

import android.content.Context
import androidx.room.*
import com.audnext.reader.core.json
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Position
import com.audnext.reader.domain.Session
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** Survives process death between session creation, the response and close. */
@Entity(tableName = "playbackTickets", primaryKeys = ["owner", "commandId"])
data class PlaybackTicket(
    val owner: String,
    val commandId: String,
    val request: String,
    val processId: String,
    val sessionId: String? = null,
)

@Entity(tableName = "branches", primaryKeys = ["owner", "branch"])
data class BranchRow(
    val owner: String,
    val branch: String,
    val bookId: String,
    val sessionData: String,
    val positionData: String,
    val baseRevision: Long,
    val nextSequence: Long = 1,
    val mode: String = "progress",
    val conflict: String? = null,
    val resolutionBody: String? = null,
    val resolutionKey: String? = null,
    val needsClose: Boolean = false,
    val error: String? = null,
    val lastReceipt: String? = null,
    val touchedAt: Long = System.currentTimeMillis(),
) {
    fun session(): Session = json.decodeFromString(sessionData)

    fun position(): Position = json.decodeFromString(positionData)

    fun canContinue(): Boolean =
        conflict == null &&
            mode == "progress" &&
            session().syncDeadlineMillis > System.currentTimeMillis() &&
            !expired()

    fun expired() = error in listOf("SYNC_WINDOW_EXPIRED", "SYNC_RECEIPT_EXPIRED")
}

@Entity(tableName = "events", primaryKeys = ["owner", "branch", "seq"])
data class EventRow(val owner: String, val branch: String, val seq: Long, val body: String)

@Entity(tableName = "batches", primaryKeys = ["owner", "branch"])
data class PendingBatch(val owner: String, val branch: String, val batchId: String, val body: String)

@Entity(tableName = "recent", primaryKeys = ["owner", "bookId"])
data class RecentRow(
    val owner: String,
    val bookId: String,
    val bookData: String,
    val positionData: String,
    val branch: String?,
    val updatedAt: Long = System.currentTimeMillis(),
    val unconfirmed: Boolean = true,
) {
    fun book(): Book = json.decodeFromString(bookData)

    fun position(): Position = json.decodeFromString(positionData)
}

@Entity(tableName = "downloads", primaryKeys = ["owner", "bookId"])
data class DownloadRow(
    val owner: String,
    val bookId: String,
    val version: String,
    val bookData: String,
    val status: String = QUEUED,
    val bytes: Long = 0,
    val total: Long = 0,
    val done: Int = 0,
    val count: Int = 0,
    val checkedAt: Long = 0,
    val validUntil: Long = 0,
    val branch: String? = null,
    val message: String = "",
    val addedAt: Long = System.currentTimeMillis(),
) {
    fun book(): Book = json.decodeFromString(bookData)

    fun valid(now: Long = System.currentTimeMillis()) = status == READY && now >= checkedAt && now < validUntil

    companion object {
        const val QUEUED = "queued"
        const val RUNNING = "running"
        const val PAUSED = "paused"
        const val FAILED = "failed"
        const val READY = "ready"
        const val DENIED = "denied"
    }
}

/** A natural end is a separate API operation from the final position and listen event. */
@Entity(tableName = "finishedBooks", primaryKeys = ["owner", "bookId"])
data class FinishRow(
    val owner: String,
    val bookId: String,
    val version: String,
    val duration: Long,
    val branch: String,
    val commandId: String,
    val revision: Long? = null,
    val error: String? = null,
)

@Entity(tableName = "marks", primaryKeys = ["owner", "bookId", "id"])
data class SavedMark(
    val owner: String,
    val bookId: String,
    val id: String,
    val positionData: String,
    val bookMs: Long,
    val note: String?,
    val remoteId: String? = null,
    val revision: Long = 0,
    val remoteNote: String? = null,
    val operationId: String? = null,
    val sentNote: String? = null,
    val error: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val bookTitle: String? = null,
    val chapterTitle: String? = null,
) {
    fun position(): Position = json.decodeFromString(positionData)

    fun dirty() = operationId != null || note != remoteNote || error != null
}

@Dao
interface ReaderDao {
    @Upsert suspend fun put(value: FinishRow)

    @Query("SELECT * FROM finishedBooks WHERE owner=:owner") suspend fun finishes(owner: String): List<FinishRow>

    @Query("SELECT * FROM finishedBooks WHERE owner=:owner") fun pendingFinishes(owner: String): Flow<List<FinishRow>>

    @Query("DELETE FROM finishedBooks WHERE owner=:owner AND bookId=:book AND commandId=:command")
    suspend fun removeFinish(owner: String, book: String, command: String)

    @Query("DELETE FROM finishedBooks WHERE owner=:owner AND bookId=:book")
    suspend fun cancelFinish(owner: String, book: String)

    @Upsert suspend fun put(mark: SavedMark)

    @Delete suspend fun remove(mark: SavedMark)

    @Query("SELECT * FROM marks WHERE owner=:owner AND bookId=:book ORDER BY bookMs, updatedAt")
    fun marks(owner: String, book: String): Flow<List<SavedMark>>

    @Query("SELECT * FROM marks WHERE owner=:owner AND bookId=:book AND id=:id")
    suspend fun mark(owner: String, book: String, id: String): SavedMark?

    @Query("SELECT * FROM marks WHERE owner=:owner AND bookId=:book")
    suspend fun listMarks(owner: String, book: String): List<SavedMark>

    @Query(
        """SELECT * FROM marks WHERE owner=:owner AND
        (operationId IS NOT NULL OR note IS NOT remoteNote OR error IS NOT NULL) ORDER BY updatedAt"""
    )
    suspend fun pendingMarks(owner: String): List<SavedMark>

    @Query(
        """SELECT * FROM marks WHERE owner=:owner AND
        (operationId IS NOT NULL OR note IS NOT remoteNote OR error IS NOT NULL) ORDER BY updatedAt"""
    )
    fun queuedMarks(owner: String): Flow<List<SavedMark>>

    @Upsert suspend fun put(ticket: PlaybackTicket)

    @Query("SELECT * FROM playbackTickets WHERE owner=:owner AND processId!=:process")
    suspend fun abandoned(owner: String, process: String): List<PlaybackTicket>

    @Query("DELETE FROM playbackTickets WHERE owner=:owner AND commandId=:command")
    suspend fun dropTicket(owner: String, command: String)

    @Query("DELETE FROM playbackTickets WHERE owner=:owner AND sessionId=:session")
    suspend fun dropSession(owner: String, session: String)

    @Upsert suspend fun put(value: BranchRow)

    @Insert suspend fun add(value: EventRow)

    @Insert suspend fun add(value: PendingBatch)

    @Upsert suspend fun put(value: RecentRow)

    @Upsert suspend fun put(value: DownloadRow)

    @Query("SELECT * FROM branches WHERE owner=:owner AND branch=:branch")
    suspend fun branch(owner: String, branch: String): BranchRow?

    @Query(
        """SELECT * FROM branches b WHERE b.owner=:owner AND
        (b.conflict IS NOT NULL OR b.needsClose=1 OR b.error IS NOT NULL OR
        EXISTS(SELECT 1 FROM events e WHERE e.owner=b.owner AND e.branch=b.branch))
        ORDER BY b.touchedAt"""
    )
    suspend fun unsent(owner: String): List<BranchRow>

    @Query("SELECT * FROM branches WHERE owner=:owner AND (conflict IS NOT NULL OR error IS NOT NULL)")
    fun problems(owner: String): Flow<List<BranchRow>>

    @Query("SELECT * FROM branches WHERE owner=:owner AND bookId=:book AND conflict IS NOT NULL LIMIT 1")
    suspend fun blocked(owner: String, book: String): BranchRow?

    @Query("DELETE FROM recent WHERE owner=:owner AND branch=:branch")
    suspend fun clearResume(owner: String, branch: String)

    @Query("SELECT COUNT(*) FROM events WHERE owner=:owner") fun pendingCount(owner: String): Flow<Int>

    @Query("SELECT * FROM events WHERE owner=:owner AND branch=:branch ORDER BY seq LIMIT :limit")
    suspend fun events(owner: String, branch: String, limit: Int): List<EventRow>

    @Query("DELETE FROM events WHERE owner=:owner AND branch=:branch AND seq <= :through")
    suspend fun acknowledge(owner: String, branch: String, through: Long)

    @Query("SELECT * FROM batches WHERE owner=:owner AND branch=:branch")
    suspend fun batch(owner: String, branch: String): PendingBatch?

    @Query("DELETE FROM batches WHERE owner=:owner AND branch=:branch")
    suspend fun removeBatch(owner: String, branch: String)

    @Query("SELECT * FROM recent WHERE owner=:owner ORDER BY updatedAt DESC LIMIT 100")
    fun recent(owner: String): Flow<List<RecentRow>>

    @Query("SELECT * FROM recent WHERE owner=:owner AND bookId=:book")
    fun watchBook(owner: String, book: String): Flow<RecentRow?>

    @Query("SELECT * FROM recent WHERE owner=:owner AND bookId=:book")
    suspend fun last(owner: String, book: String): RecentRow?

    @Query("UPDATE recent SET unconfirmed=0 WHERE owner=:owner AND branch=:branch")
    suspend fun confirmed(owner: String, branch: String)

    @Query("SELECT * FROM downloads WHERE owner=:owner ORDER BY addedAt DESC")
    fun downloads(owner: String): Flow<List<DownloadRow>>

    @Query(
        """SELECT * FROM downloads WHERE owner=:owner AND status IN ('queued','running')
        AND (:exceptBook IS NULL OR bookId != :exceptBook)
        ORDER BY CASE WHEN status='running' THEN 0 WHEN message='' THEN 1 ELSE 2 END,
        addedAt, bookId LIMIT 1"""
    )
    suspend fun nextDownload(owner: String, exceptBook: String? = null): DownloadRow?

    @Query("UPDATE downloads SET status='paused', message='' WHERE owner=:owner AND status IN ('queued','running')")
    suspend fun pauseDownloads(owner: String)

    @Query("UPDATE downloads SET status='queued', message='' WHERE owner=:owner AND status='paused'")
    suspend fun continueDownloads(owner: String)

    @Query("SELECT * FROM downloads WHERE owner=:owner AND bookId=:book")
    suspend fun download(owner: String, book: String): DownloadRow?

    @Query("SELECT * FROM downloads WHERE owner=:owner AND bookId=:book")
    fun watchDownload(owner: String, book: String): Flow<DownloadRow?>

    @Query("DELETE FROM downloads WHERE owner=:owner AND bookId=:book") suspend fun remove(owner: String, book: String)

    @Query(
        """DELETE FROM branches WHERE owner=:owner AND touchedAt<:before AND needsClose=0
        AND conflict IS NULL AND error IS NULL
        AND branch NOT IN (SELECT branch FROM downloads WHERE owner=:owner AND branch IS NOT NULL)
        AND branch NOT IN (SELECT branch FROM events WHERE owner=:owner)
        AND branch NOT IN (SELECT branch FROM batches WHERE owner=:owner)"""
    )
    suspend fun prune(owner: String, before: Long)
}

@Database(
    entities =
        [
            BranchRow::class,
            EventRow::class,
            PendingBatch::class,
            RecentRow::class,
            DownloadRow::class,
            PlaybackTicket::class,
            SavedMark::class,
            FinishRow::class,
            DeviceTitle::class,
            DevicePart::class,
            DevicePlaylist::class,
            DailyListen::class,
            DeviceChapter::class,
        ],
    version = 8,
    autoMigrations =
        [
            AutoMigration(from = 1, to = 2),
            AutoMigration(from = 2, to = 3),
            AutoMigration(from = 3, to = 4),
            AutoMigration(from = 4, to = 5),
            AutoMigration(from = 5, to = 6),
            AutoMigration(from = 6, to = 7),
            AutoMigration(from = 7, to = 8),
        ],
    exportSchema = true,
)
abstract class ReaderDb : RoomDatabase() {
    abstract fun dao(): ReaderDao

    abstract fun history(): HistoryDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): ReaderDb =
        Room.databaseBuilder(context, ReaderDb::class.java, "audnext.db").build()

    @Provides fun dao(db: ReaderDb): ReaderDao = db.dao()

    @Provides fun history(db: ReaderDb): HistoryDao = db.history()
}
