package com.audnext.reader.update

import android.content.Context
import android.os.storage.StorageManager
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.audnext.reader.BuildConfig
import com.audnext.reader.core.json
import com.audnext.reader.data.Connectivity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString

private val Context.updateStore by preferencesDataStore(name = "android_updates")

// Keep the existing 4 MiB margin. Only ask Android to reclaim cache if needed.
internal fun requireUpdateSpace(
    packageSize: Long,
    usableBytes: Long,
    reclaim: (Long) -> Boolean,
) {
    val required = packageSize + 4L * 1024 * 1024
    if (usableBytes >= required) return
    val available =
        try {
            reclaim(required)
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
    if (!available) throw UpdateError("可用空间不足")
}

internal data class UpdateState(
    val launchCheck: Boolean = true,
    val checkedAt: Long = 0,
    val checking: Boolean = false,
    val error: String? = null,
    val catalog: List<AndroidRelease> = emptyList(),
    val received: Long? = null,
    val ready: Boolean = false,
    val downloadError: String? = null,
    val prompt: Boolean = false,
) {
    val available
        get() = catalog.firstOrNull()?.takeIf { it.newerThan(BuildConfig.VERSION_NAME) }

    val downloadActive
        get() = received != null
}

// All screens and the launch reminder observe one process-wide operation, independent of a reader
// login.
@Singleton
class AppUpdates
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val connectivity: Connectivity,
) {
    private val store = context.updateStore
    private val autoKey = booleanPreferencesKey("startup")
    private val recordKey = stringPreferencesKey("releases")
    private val scheduleKey = stringPreferencesKey("schedule")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val source by lazy { UpdateSource() }
    private val mutable = MutableStateFlow(UpdateState())
    internal val state = mutable.asStateFlow()
    private var checking: Job? = null
    private var transfer: Job? = null
    private var cached: UpdateRecord? = null
    private var schedule = UpdateSchedule()
    private var foreground = false
    private var startup: Job? = null
    private var promptAllowed = false
    private var launchChoice: Boolean? = null
    private val root
        get() = File(context.cacheDir, "app-updates")

    private fun target(release: AndroidRelease) = File(File(root, "ready"), release.filename)

    private val loaded = scope.async {
        val prefs =
            store.data
                .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
                .first()
        val auto = launchChoice ?: prefs[autoKey] ?: true
        schedule =
            prefs[scheduleKey]?.let {
                runCatching { json.decodeFromString<UpdateSchedule>(it) }.getOrNull()
            } ?: UpdateSchedule()
        val record =
            prefs[recordKey]
                ?.let { runCatching { json.decodeFromString<UpdateRecord>(it) }.getOrNull() }
                ?.takeIf { it.current() != null && it.releases.all(AndroidRelease::valid) }
        val next = record?.current()?.takeIf { it.newerThan(BuildConfig.VERSION_NAME) }
        val ready =
            withContext(Dispatchers.IO) {
                root
                    .listFiles()
                    ?.filter { it.isFile && it.name.startsWith("partial-") }
                    ?.forEach { it.delete() }
                File(root, "ready")
                    .listFiles()
                    ?.filter { it.name != next?.filename }
                    ?.forEach { it.delete() }
                next != null && target(next).isFile && target(next).length() == next.size
            }
        mutable.update {
            it.copy(
                launchCheck = launchChoice ?: auto,
                checkedAt = record?.checkedAt ?: 0,
                catalog = record?.releases.orEmpty(),
                ready = ready,
            )
        }
        cached = record
    }

    // A media service can keep the process alive across multiple visits to the activity.
    fun onForeground() {
        if (foreground) return
        foreground = true
        promptAllowed = true
        startup = scope.launch {
            loaded.await()
            if (
                !state.value.launchCheck ||
                    !promptAllowed ||
                    state.value.downloadActive ||
                    state.value.checking
            )
                return@launch
            if (!schedule.due(cached, System.currentTimeMillis())) {
                remindFromCache()
                return@launch
            }
            if (connectivity.network.value == null) {
                remindFromCache()
                if (state.value.prompt) return@launch
                connectivity.network.filterNotNull().first()
            }
            if (state.value.launchCheck && promptAllowed) refresh(automatic = true)
        }
    }

    fun onBackground() {
        foreground = false
        dismiss()
    }

    private fun remindFromCache() {
        if (state.value.ready || cached?.fresh(System.currentTimeMillis()) == true) remind()
    }

    private fun remind() {
        val current = state.value
        val release = current.available ?: return
        if (
            promptAllowed &&
                current.launchCheck &&
                schedule.canRemind(release.version, System.currentTimeMillis()) &&
                !current.downloadActive
        )
            mutable.update { it.copy(prompt = true) }
    }

    fun setAutomatic(enabled: Boolean) {
        launchChoice = enabled
        if (!enabled) dismiss()
        mutable.update { it.copy(launchCheck = enabled) }
        scope.launch { save { it[autoKey] = enabled } }
    }

    fun dismiss() {
        promptAllowed = false
        startup?.cancel()
        mutable.update { it.copy(prompt = false) }
    }

    fun snooze() {
        val version = state.value.available?.version ?: return
        schedule = schedule.snooze(version, System.currentTimeMillis())
        dismiss()
        scope.launch { saveSchedule() }
    }

    private suspend fun saveSchedule() {
        val encoded = json.encodeToString(schedule)
        save { it[scheduleKey] = encoded }
    }

    private suspend fun save(change: (MutablePreferences) -> Unit) {
        try {
            store.edit { change(it) }
        } catch (_: IOException) {
            mutable.update { it.copy(error = "无法保存更新设置") }
        }
    }

    fun check() {
        dismiss()
        scope.launch {
            loaded.await()
            refresh(automatic = false)
        }
    }

    private fun refresh(automatic: Boolean) {
        if (checking?.isActive == true || transfer?.isActive == true) return
        checking = scope.launch {
            mutable.update { it.copy(checking = true, error = null) }
            try {
                if (automatic) {
                    schedule = schedule.copy(attemptedAt = System.currentTimeMillis())
                    saveSchedule()
                }
                val record = source.releases(if (automatic) cached else null)
                val changed = record != cached
                cached = record
                mutable.update { old ->
                    val same =
                        old.available?.let { previous ->
                            val latest = record.current()
                            previous.version == latest?.version &&
                                previous.sha256 == latest.sha256 &&
                                previous.size == latest.size
                        } == true
                    old.copy(
                        catalog = record.releases,
                        checkedAt = record.checkedAt,
                        checking = false,
                        ready = same && old.ready,
                        downloadError = null,
                        prompt = false,
                    )
                }
                if (automatic) remind()
                if (changed) save { it[recordKey] = json.encodeToString(record) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update {
                    it.copy(checking = false, error = (e as? UpdateError)?.reason ?: "检查失败，请重试")
                }
                if (automatic) remindFromCache()
            }
        }
    }

    fun download() {
        val release = state.value.available ?: return
        if (transfer?.isActive == true || state.value.checking) return
        dismiss()
        transfer = scope.launch {
            val file = target(release)
            var part: File? = null
            val job = currentCoroutineContext().job
            mutable.update {
                it.copy(received = 0, ready = false, downloadError = null, prompt = false)
            }
            try {
                part =
                    withContext(Dispatchers.IO) {
                        file.parentFile?.mkdirs()
                        requireUpdateSpace(release.size, root.usableSpace) { required ->
                            val storage = context.getSystemService(StorageManager::class.java)
                                ?: return@requireUpdateSpace false
                            val volume = storage.getUuidForPath(root)
                            if (storage.getAllocatableBytes(volume) < required)
                                return@requireUpdateSpace false
                            storage.allocateBytes(volume, required)
                            true
                        }
                        File.createTempFile("partial-", ".apk", root)
                    }
                val tmp = part
                source.download(release, tmp) { bytes ->
                    if (job.isActive)
                        mutable.update {
                            if (it.received == null) it else it.copy(received = bytes)
                        }
                }
                withContext(Dispatchers.IO) {
                    validatePackage(context, tmp, release)
                    ensureActive()
                    if (!tmp.renameTo(file)) throw UpdateError("无法保存安装包")
                }
                mutable.update { it.copy(received = null, ready = true) }
            } catch (e: CancellationException) {
                mutable.update { it.copy(received = null) }
                throw e
            } catch (e: Exception) {
                mutable.update {
                    it.copy(
                        received = null,
                        downloadError = (e as? UpdateError)?.reason ?: "下载失败，请重试",
                    )
                }
            } finally {
                part?.delete()
            }
        }
    }

    fun cancel() {
        transfer?.cancel()
    }

    internal suspend fun installFile(): File? {
        val release = state.value.available ?: return null
        if (!state.value.ready) return null
        val file = target(release)
        return try {
            withContext(Dispatchers.IO) { validatePackage(context, file, release) }
            file.takeIf { state.value.available == release }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            file.delete()
            mutable.update {
                it.copy(ready = false, downloadError = (e as? UpdateError)?.reason ?: "请重新下载")
            }
            null
        }
    }
}
