package com.audnext.reader.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.audnext.reader.core.digest
import com.audnext.reader.core.json
import com.audnext.reader.domain.*
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

data class CaptionSource(val owner: String, val item: String, val version: String, val track: String? = null) {
    fun bounds(layout: Timeline): Pair<Long, Long> {
        require(layout.mediaVersionId == version) { "书籍版本已变更" }
        if (track == null) return 0L to layout.durationMs
        val resource = layout.tracks.singleOrNull { it.trackId == track } ?: error("音轨已改变")
        return resource.offsetMs to resource.durationMs
    }
}

/**
 * The selected subtitle file is decoded into a private, version-scoped copy. Do not retain document access and never
 * send captions to the site or to another reading space.
 */
@Singleton
class CaptionStore
@Inject
constructor(@param:ApplicationContext private val context: Context, private val settings: Settings) {
    private val root = File(context.noBackupFilesDir, "captions")

    private fun directory(owner: String) = File(root, owner.digest())

    private val changes = Mutex()

    private fun file(source: CaptionSource): AtomicFile {
        val folder = File(File(directory(source.owner), source.item.digest()), source.version.digest())
        return AtomicFile(File(folder, (source.track?.digest() ?: "book") + ".json"))
    }

    suspend fun load(source: CaptionSource): TimedText? =
        withContext(Dispatchers.IO) {
            changes.withLock {
                val store = file(source)
                val bytes =
                    try {
                        store.readFully()
                    } catch (_: java.io.FileNotFoundException) {
                        return@withLock null
                    }
                val result = runCatching {
                    json.decodeFromString<TimedText>(bytes.toString(Charsets.UTF_8))
                }
                    .getOrElse { error("字幕副本无法读取，请重新选择原文件") }
                check(result.cues.isNotEmpty()) { "字幕为空，请重新选择文件" }
                result
            }
        }

    suspend fun read(uri: Uri, layout: Timeline, key: CaptionSource): TimedText =
        withContext(Dispatchers.IO) {
            require(uri.scheme == "content") { "请使用系统文件选择器选择字幕" }
            val resolver = context.contentResolver
            val filename =
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0)?.substringAfterLast('/') else null
                } ?: "本机字幕"
            val bytes = ByteArrayOutputStream()
            val input = resolver.openInputStream(uri) ?: error("无法打开字幕文件")
            input.use {
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = it.read(buffer)
                    if (size < 1) break
                    require(bytes.size() + size <= CaptionParser.MAXIMUM_BYTES) { "请选择不超过 4 MB 的字幕文件" }
                    bytes.write(buffer, 0, size)
                }
            }
            val (start, duration) = key.bounds(layout)
            CaptionParser.parse(bytes.toByteArray(), filename, duration, start)
        }

    suspend fun save(source: CaptionSource, data: TimedText) =
        withContext(Dispatchers.IO) {
            changes.withLock {
                val store = file(source)
                val bytes = json.encodeToString(data).toByteArray()
                currentCoroutineContext().ensureActive()
                val output = store.startWrite()
                try {
                    output.write(bytes)
                    store.finishWrite(output)
                } catch (e: Exception) {
                    store.failWrite(output)
                    throw e
                }
                rememberScope(source)
            }
        }

    suspend fun rememberScope(source: CaptionSource) {
        settings.set(source.owner) { p ->
            val mode = CaptionPreference(source.version, source.track != null)
            p.copy(captionScopes = p.captionScopes + (source.item to mode))
        }
    }

    suspend fun remove(source: CaptionSource) =
        withContext(Dispatchers.IO) {
            changes.withLock {
                val target = file(source)
                target.delete()
                val present =
                    target.baseFile.parentFile?.listFiles()?.filter { it.isFile && it.extension == "json" }.orEmpty()
                settings.set(source.owner) { p ->
                    val remaining = p.captionScopes - source.item
                    val scope = CaptionPreference(source.version, present.none { it.name == "book.json" })
                    p.copy(captionScopes = if (present.isEmpty()) remaining else remaining + (source.item to scope))
                }
            }
        }

    suspend fun usage(owner: String) =
        withContext(Dispatchers.IO) {
            changes.withLock { directory(owner).walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        }

    suspend fun clear(owner: String) =
        withContext(Dispatchers.IO) {
            changes.withLock {
                check(directory(owner).deleteRecursively()) { "未能清理全部字幕副本" }
                settings.set(owner) { it.copy(captionScopes = emptyMap()) }
            }
        }
}
