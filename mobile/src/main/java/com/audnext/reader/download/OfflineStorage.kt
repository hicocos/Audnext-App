package com.audnext.reader.download

import android.content.Context
import android.graphics.Bitmap
import android.os.storage.StorageManager
import android.util.AtomicFile
import androidx.core.graphics.drawable.toBitmap
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.audnext.reader.core.hex
import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import okhttp3.Request

internal class DamagedTrack : IllegalStateException("请在下载中心点重试，只会重新下载缺失或损坏的音轨")

data class OfflineCopy(
    val row: DownloadRow,
    val manifest: DownloadManifest,
    val book: Book,
    val serverPosition: Position? = null,
) {
    private val resources = manifest.files.associateBy { it.trackIds.single() }

    fun entry(trackId: String): DownloadEntry = resources[trackId] ?: error("本机缺少这条音轨，请重新下载")
}

@Singleton
class OfflineStorage @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val root = File(context.noBackupFilesDir, "audiobooks")
    private val allocation = context.getSystemService(StorageManager::class.java)

    fun freeSpace(): Long {
        val base = context.noBackupFilesDir
        return runCatching { allocation.getAllocatableBytes(allocation.getUuidForPath(base)) }
            .getOrElse { base.usableSpace }
    }

    /** Credit verified files and partial data already present when resuming. */
    fun reserve(row: DownloadRow, entries: List<DownloadEntry>) {
        var required = 0L
        for (item in entries) {
            val full = resource(row, item, "audio")
            if (full.length() == item.lengthBytes) continue
            val partial = resource(row, item, "part").length().coerceAtMost(item.lengthBytes)
            required = Math.addExact(required, item.lengthBytes - partial)
        }
        val available = freeSpace()
        check(available >= required + 8L * 1024 * 1024) {
            "剩余空间不足，还需要下载 ${sizeText(required)}，本机可用 ${sizeText(available)}"
        }
    }

    private fun folder(row: DownloadRow): File {
        require(row.owner.matches(Regex("[0-9a-f]{64}")))
        return File(root, "${row.owner}/${UUID.fromString(row.version)}")
    }

    private fun resource(row: DownloadRow, entry: DownloadEntry, type: String) =
        File(folder(row), "${UUID.fromString(entry.resourceId)}.$type")

    private fun meta(row: DownloadRow) = AtomicFile(File(folder(row), "download.json"))

    private fun info(row: DownloadRow) = AtomicFile(File(folder(row), "book.json"))

    private inline fun writeAtomically(file: AtomicFile, block: (FileOutputStream) -> Unit) {
        val handle = file.startWrite()
        try {
            block(handle)
            file.finishWrite(handle)
        } catch (e: Exception) {
            file.failWrite(handle)
            throw e
        }
    }

    /** Store the full description once. The download queue and Room observers only carry cards. */
    fun saveDetails(row: DownloadRow, book: Book) {
        require(book.itemId == row.bookId && book.mediaVersionId == row.version)
        val content = json.encodeToString(book.copy(timeline = null))
        writeAtomically(info(row)) { it.write(content.toByteArray()) }
    }

    private fun details(row: DownloadRow): Book {
        val metadata = info(row)
        val saved =
            if (metadata.baseFile.isFile)
                runCatching {
                    json.decodeFromString<Book>(String(metadata.readFully()))
                }
                    .getOrNull()
            else null
        return saved?.takeIf { it.itemId == row.bookId && it.mediaVersionId == row.version } ?: row.book()
    }

    fun cover(row: DownloadRow): File? = File(folder(row), "cover.jpg").takeIf { it.isFile && it.length() > 0 }

    /** The ordinary Coil cache may be evicted. Keep a bounded, decoded thumbnail with the audio. */
    suspend fun storeCover(connection: Connection, row: DownloadRow) {
        require(connection.id == row.owner)
        val cover = row.book().cover ?: return
        if (cover(row) != null) return
        val request =
            ImageRequest.Builder(context)
                .data(resourceUrl(connection.site, "${cover.url}/480"))
                .size(480, 480)
                .allowHardware(false)
                .precision(coil.size.Precision.EXACT)
                .build()
        val result = connection.images.execute(request) as? SuccessResult ?: return
        val bitmap = result.drawable.toBitmap()
        writeAtomically(AtomicFile(File(folder(row), "cover.jpg"))) { output ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output))
        }
    }

    fun snapshot(row: DownloadRow): DownloadManifest? =
        if (meta(row).baseFile.exists()) {
            json.decodeFromString<DownloadManifest>(String(meta(row).readFully()))
        } else null

    fun save(row: DownloadRow, manifest: DownloadManifest) {
        manifest.validate(row.bookId, row.version)
        check(folder(row).isDirectory || folder(row).mkdirs()) { "无法创建离线目录" }
        val previous = snapshot(row)
        if (previous != null) {
            check(previous.timeline == manifest.timeline) { "已下载版本的时间轴发生变化，请移除后重新下载" }
            val entries = previous.files.associateBy { it.resourceId }
            manifest.files.forEach { file ->
                val old = entries[file.resourceId] ?: return@forEach
                check(old.copy(etag = file.etag) == file) { "音轨文件发生变化，请重新下载" }
                if (old.etag != file.etag) resource(row, file, "part").delete()
            }
        }
        writeAtomically(meta(row)) { it.write(json.encodeToString(manifest).toByteArray()) }
    }

    fun open(row: DownloadRow): OfflineCopy {
        check(row.valid()) { "离线许可已过期，请联网更新" }
        val manifest = snapshot(row) ?: error("下载清单缺失，请重新下载")
        check(manifest.itemId == row.bookId && manifest.mediaVersionId == row.version)
        return OfflineCopy(row, manifest, details(row).copy(timeline = manifest.timeline))
    }

    suspend fun verifiedFile(copy: OfflineCopy, track: String): File =
        withContext(Dispatchers.IO) {
            val entry = copy.entry(track)
            val file = resource(copy.row, entry, "audio")
            if (!matches(file, entry)) throw DamagedTrack()
            file
        }

    fun remove(row: DownloadRow) {
        check(folder(row).deleteRecursively()) { "部分文件无法移除，请稍后重试" }
    }

    private suspend fun matches(file: File, entry: DownloadEntry): Boolean {
        if (!file.isFile || file.length() != entry.lengthBytes) return false
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = stream.read(buffer)
                if (size < 0) break
                hash.update(buffer, 0, size)
            }
        }
        return hash.digest().hex() == entry.sha256
    }

    suspend fun transfer(
        row: DownloadRow,
        remote: PlaybackEndpoint,
        entry: DownloadEntry,
        progress: suspend (Long, Int) -> Unit,
    ) = coroutineScope {
        val file = resource(row, entry, "audio")
        if (matches(file, entry)) return@coroutineScope
        if (file.exists()) check(file.delete()) { "无法移除损坏的音轨" }
        val part = resource(row, entry, "part")
        val size = entry.lengthBytes
        if (part.length() > size) part.delete()
        var offset = part.length()
        check(folder(row).usableSpace > size - offset + 8L * 1024 * 1024) { "本机剩余空间不足，请释放空间后重试" }
        if (offset < size) {
            val expectedUrl = "/api/v1/media/${row.version}/downloads/${entry.resourceId}"
            require(entry.url == expectedUrl) { "下载地址与清单不符" }
            val request =
                Request.Builder()
                    .url(resourceUrl(remote.origin, entry.url))
                    .header("Accept-Encoding", "identity")
                    .apply {
                        if (offset > 0) {
                            header("Range", "bytes=$offset-")
                            header("If-Range", entry.etag)
                        }
                    }
                    .build()
            val call = remote.client.newCall(request)
            // Cancelling a worker must also unblock a socket waiting for the next audio bytes.
            val cancellation =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
            try {
                call.execute().use { response ->
                    check(
                        response.headers("ETag") == listOf(entry.etag) &&
                            response.header("Content-Encoding", "identity") == "identity"
                    ) {
                        "服务器返回的音频版本与清单不匹配"
                    }
                    when (response.code) {
                        206 ->
                            check(
                                offset > 0 &&
                                    response.headers("Content-Range") == listOf("bytes $offset-${size - 1}/$size")
                            ) {
                                "断点续传区间不正确"
                            }
                        200 -> {
                            check(response.header("Content-Range") == null)
                            offset = 0
                        }
                        else -> error("不支持的下载响应")
                    }
                    check(response.headers("Content-Length") == listOf((size - offset).toString())) { "音轨长度与清单不匹配" }
                    requireNotNull(response.body).byteStream().use { input ->
                        FileOutputStream(part, offset > 0).use { output ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                offset += count
                                check(offset <= size) { "服务器返回的数据超出音轨长度" }
                                output.write(buffer, 0, count)
                                progress(offset, count)
                            }
                            output.fd.sync()
                        }
                    }
                }
            } catch (e: ApiFailure) {
                if (e.status == 416) part.delete()
                throw e
            } finally {
                cancellation.cancel()
            }
        }
        if (!matches(part, entry)) {
            part.delete()
            throw IOException("校验文件失败")
        }
        check(part.renameTo(file)) { "无法保存已校验的音频文件" }
    }
}
