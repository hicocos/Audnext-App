package com.audnext.reader.data

import com.audnext.reader.domain.newId
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
data class SkipRecord(
    val itemId: String,
    val revision: Long,
    val introSeconds: Int,
    val outroSeconds: Int,
) {
    fun checked(item: String): SkipSettings {
        check(itemId == item && revision in 0..9007199254740991L)
        check(introSeconds in 0..180 && outroSeconds in 0..180)
        return SkipSettings(introSeconds, outroSeconds, revision)
    }
}

@Serializable
data class SkipChange(val expectedRevision: Long, val introSeconds: Int, val outroSeconds: Int)

enum class SkipResult {
    SAVED,
    PENDING,
    LOCAL,
    CONFLICT,
}

/** A reset is a versioned write too. Only explicit edits create an upload. */
internal fun Preferences.withSkip(item: String, value: SkipSettings): Preferences {
    val next = if (value == SkipSettings()) skip - item else skip + (item to value)
    return if (skip == next) this else copy(skip = next)
}

@Singleton
class SkipStore @Inject constructor(private val settings: Settings) {
    private val writes = Mutex()

    private suspend fun read(owner: String, item: String) =
        settings.forUser(owner).first().skip[item] ?: SkipSettings()

    suspend fun hasPending(owner: String) =
        settings.forUser(owner).first().skip.values.any { it.pendingKey != null }

    suspend fun refresh(connection: Connection, item: String): SkipSettings {
        val owner = connection.id
        val previous = read(owner, item)
        if (previous.pendingKey != null) return previous
        val remote = connection.reader.skipSettings(item).checked(item)
        // A slow read may return after a newer local edit or a confirmed write.
        if (remote != previous && remote.revision >= previous.revision) {
            settings.set(owner) { prefs ->
                val current = prefs.skip[item] ?: SkipSettings()
                if (current == previous) prefs.withSkip(item, remote) else prefs
            }
        }
        return read(owner, item)
    }

    suspend fun save(
        connection: Connection,
        item: String,
        change: SkipChange,
        online: Boolean,
    ): SkipResult = writes.withLock {
        require(change.introSeconds in 0..180 && change.outroSeconds in 0..180)
        val pending =
            SkipSettings(change.introSeconds, change.outroSeconds, change.expectedRevision, newId())
        // Keep the exact request and key across process death and ambiguous network errors.
        var queued = false
        settings.set(connection.id) { prefs ->
            val current = prefs.skip[item] ?: SkipSettings()
            if (current.revision != change.expectedRevision) return@set prefs
            queued = true
            prefs.withSkip(item, pending)
        }
        if (!queued) return@withLock SkipResult.CONFLICT
        if (!online) return@withLock SkipResult.PENDING
        try {
            send(connection, item, pending)
        } catch (_: IOException) {
            SkipResult.PENDING
        }
    }

    suspend fun upload(connection: Connection) {
        val owner = connection.id
        for ((item, value) in settings.forUser(owner).first().skip) {
            if (value.pendingKey == null) continue
            writes.withLock {
                if (read(owner, item) == value) send(connection, item, value)
            }
        }
    }

    private suspend fun send(
        connection: Connection,
        item: String,
        pending: SkipSettings,
    ): SkipResult {
        val api = connection.reader
        val change = SkipChange(pending.revision, pending.introSeconds, pending.outroSeconds)
        var outcome = SkipResult.SAVED
        val result =
            try {
                val value =
                    api.setSkipSettings(item, change, requireNotNull(pending.pendingKey))
                        .checked(item)
                check(
                    value.revision == pending.revision + 1 &&
                        value.introSeconds == pending.introSeconds &&
                        value.outroSeconds == pending.outroSeconds
                )
                value
            } catch (error: ApiFailure) {
                when {
                    error.code == "REVISION_MISMATCH" -> {
                        // Do not replay an offline edit against someone else's newer revision.
                        outcome = SkipResult.CONFLICT
                        api.skipSettings(item).checked(item)
                    }
                    error.temporary || error.status == 401 -> throw error
                    else -> {
                        // Older sites lack the endpoint. Retain the local rule without retrying
                        // forever.
                        outcome = SkipResult.LOCAL
                        pending.copy(pendingKey = null)
                    }
                }
            }
        settings.set(connection.id) { prefs ->
            if (prefs.skip[item] == pending) prefs.withSkip(item, result) else prefs
        }
        return outcome
    }
}
