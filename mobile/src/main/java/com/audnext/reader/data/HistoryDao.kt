package com.audnext.reader.data

import androidx.room.*
import com.audnext.reader.core.json
import com.audnext.reader.domain.*
import kotlinx.coroutines.flow.Flow

// Retain the four legacy tables to preserve upgrade data. There are no library queries
// or playback paths for them. Active history and bookmarks always use a signed-in profile.
@Entity(tableName = "deviceTitles", indices = [Index(value = ["sourceKey"], unique = true)])
data class DeviceTitle(
    @PrimaryKey val id: String,
    val version: String,
    val sourceKey: String,
    val title: String,
    val author: String,
    val narrator: String,
    val durationMs: Long,
    val count: Int,
    val bytes: Long,
    val favorite: Boolean = false,
    val completed: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val coverRevision: Long = 0,
)

@Entity(
    tableName = "deviceParts",
    primaryKeys = ["bookId", "ordinal"],
    indices = [Index("grantUri"), Index(value = ["trackId"], unique = true)],
    foreignKeys =
        [
            ForeignKey(
                entity = DeviceTitle::class,
                parentColumns = ["id"],
                childColumns = ["bookId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
)
data class DevicePart(
    val bookId: String,
    val ordinal: Int,
    val trackId: String,
    val uri: String,
    val grantUri: String,
    val displayName: String,
    val label: String,
    val durationMs: Long,
    val bytes: Long,
    val mime: String?,
    val directoryId: String? = null,
)

@Entity(
    tableName = "deviceChapters",
    primaryKeys = ["bookId", "ordinal", "startMs"],
    foreignKeys =
        [
            ForeignKey(
                entity = DevicePart::class,
                parentColumns = ["bookId", "ordinal"],
                childColumns = ["bookId", "ordinal"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
)
data class DeviceChapter(val bookId: String, val ordinal: Int, val startMs: Long, val label: String)

@Entity(tableName = "deviceLists")
data class DevicePlaylist(
    @PrimaryKey val id: String,
    val label: String?,
    val revision: Long,
    val itemIds: String,
)

@Entity(tableName = "dailyListening", primaryKeys = ["owner", "day", "bookId"])
data class DailyListen(val owner: String, val day: String, val bookId: String, val milliseconds: Long)

data class DayTotal(val day: String, val milliseconds: Long, val titles: Int)

data class DayBook(val bookId: String, val milliseconds: Long, val bookData: String?) {
    val book: Book? by lazy { bookData?.let { runCatching { json.decodeFromString<Book>(it) }.getOrNull() } }
}

@Dao
interface HistoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedDay(value: DailyListen)

    @Query(
        "UPDATE dailyListening SET milliseconds=milliseconds+:elapsed WHERE owner=:owner AND bookId=:book AND day=:day"
    )
    suspend fun addTime(owner: String, book: String, day: String, elapsed: Long)

    @Query("SELECT MIN(day) FROM dailyListening WHERE owner=:owner") fun firstDay(owner: String): Flow<String?>

    @Query(
        """SELECT l.bookId,l.milliseconds,r.bookData FROM dailyListening l
        LEFT JOIN recent r ON r.owner=l.owner AND r.bookId=l.bookId
        WHERE l.owner=:owner AND l.day=:day ORDER BY l.milliseconds DESC,l.bookId"""
    )
    fun onDay(owner: String, day: String): Flow<List<DayBook>>

    @Query(
        """SELECT day,SUM(milliseconds) AS milliseconds,COUNT(*) AS titles FROM dailyListening
        WHERE owner=:owner AND day>=:start AND day<:end GROUP BY day ORDER BY day"""
    )
    fun month(owner: String, start: String, end: String): Flow<List<DayTotal>>

    @Query("DELETE FROM dailyListening WHERE owner=:owner AND (:day IS NULL OR day=:day)")
    suspend fun clearListening(owner: String, day: String?)

    @Query(
        """SELECT day,SUM(milliseconds) AS milliseconds,COUNT(*) AS titles FROM dailyListening
        WHERE owner=:owner AND day>=:start GROUP BY day ORDER BY day DESC"""
    )
    fun totals(owner: String, start: String): Flow<List<DayTotal>>

    @Query(
        "SELECT * FROM recent WHERE owner=:owner AND bookId IN (SELECT bookId FROM marks WHERE owner=:owner AND note IS NOT NULL)"
    )
    fun markedTitles(owner: String): Flow<List<RecentRow>>

    @Query("SELECT * FROM marks WHERE owner=:owner AND note IS NOT NULL ORDER BY updatedAt DESC")
    fun allMarks(owner: String): Flow<List<SavedMark>>
}
