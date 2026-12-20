package com.audnext.reader.data

import android.util.JsonReader
import android.util.JsonToken
import com.audnext.reader.domain.epochMillis
import java.io.ByteArrayInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable data class ExportJob(val exportId: String)

@Serializable
data class ExportStatus(
    val state: String,
    val exportId: String? = null,
    val expiresAt: String? = null,
    val error: String? = null,
    val pageNumber: Long? = null,
    val hasMore: Boolean = false,
) {
    fun requireReady(now: Long = System.currentTimeMillis()): String {
        check(state == "ready" && (pageNumber ?: 0) > 0 && !exportId.isNullOrBlank()) { "导出卷尚未准备好" }
        check(expiresAt != null && expiresAt.epochMillis() > now) { "导出卷已到期，请刷新" }
        return exportId
    }
}

/** Kept only while the user chooses a save location. No cache, credentials or temporary files. */
internal class PersonalRecords(
    val data: ByteArray,
    val owner: String,
    val job: String,
    val page: Long,
    val progress: Int,
    val bookmarks: Int,
    val history: Int,
) {
    fun discard() = data.fill(0)
}

private const val MAX_EXPORT = 16L * 1024 * 1024

/**
 * Check the account, version and volume before invoking the system file chooser. Parse only the envelope and counts.
 * Preserve the original JSON without transforming notes.
 */
internal suspend fun Connection.personalRecords(status: ExportStatus): PersonalRecords =
    withContext(Dispatchers.IO) {
        val job = status.requireReady()
        val data =
            reader.readRecordExport(job).use { response ->
                check(response.contentType()?.subtype == "json") { "站点未返回 JSON 导出文件" }
                val source = response.source()
                check(response.contentLength() <= MAX_EXPORT && !source.request(MAX_EXPORT + 1)) {
                    "导出卷超过 16 MB，请联系管理员"
                }
                source.readByteArray()
            }
        try {
            JsonReader(ByteArrayInputStream(data).reader(Charsets.UTF_8)).use { reader ->
                fun records(): Int {
                    var count = 0
                    reader.beginArray()
                    while (reader.hasNext()) {
                        ensureActive()
                        check(reader.peek() == JsonToken.BEGIN_OBJECT && ++count <= 2000) { "导出记录数或格式有误" }
                        reader.skipValue()
                    }
                    reader.endArray()
                    return count
                }
                val keys = mutableSetOf<String>()
                var progress = -1
                var bookmarks = -1
                var history = -1
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    check(keys.add(key)) { "导出数据包含重复字段" }
                    when (key) {
                        "format_version" -> check(reader.nextInt() == 1) { "此版本暂不支持该导出格式" }
                        "user_id" -> check(reader.nextString() == profile.userId) { "导出文件与当前账号不匹配" }
                        "page_number" -> check(reader.nextLong() == status.pageNumber) { "导出卷号已变化，请刷新" }
                        "has_more" -> check(reader.nextBoolean() == status.hasMore) { "导出状态已变化，请刷新" }
                        "progress" -> progress = records()
                        "bookmarks" -> bookmarks = records()
                        "history" -> history = records()
                        else -> error("导出格式有变化，请检查站点版本")
                    }
                }
                reader.endObject()
                check(keys.size == 7 && reader.peek() == JsonToken.END_DOCUMENT) { "导出卷不完整，请重新下载" }
                PersonalRecords(data, id, job, requireNotNull(status.pageNumber), progress, bookmarks, history)
            }
        } catch (e: Exception) {
            data.fill(0)
            throw e
        }
    }
