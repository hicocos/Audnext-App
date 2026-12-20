@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.LocalDate
import kotlinx.coroutines.*

internal data class NoteDraft(val owner: String, val book: Book, val at: Long)

@Composable
internal fun ListeningNote(
    title: String,
    chapter: String?,
    at: Long,
    initial: String,
    close: () -> Unit,
    save: suspend (String) -> Unit,
) {
    val r = reader
    var value by
        rememberSaveable(title, at, initial, stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    fun dismiss() {
        if (busy) return
        if (value.text.trim() != initial.trim()) confirm = true else close()
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(if (initial.isBlank()) "写听书笔记" else "编辑书签") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                )
                Hint(
                    listOfNotNull(chapter?.takeUnless { it == title }, clock(at))
                        .joinToString("  ·  "),
                    Modifier.padding(vertical = 6.dp),
                    color = colors.primary,
                    maxLines = 2,
                )
                OutlinedTextField(
                    value,
                    { change ->
                        if (change.text.length <= 2048) value = change
                    },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    enabled = !busy,
                    minLines = 3,
                    maxLines = 7,
                    placeholder = { Text("记下此刻的想法…") },
                    supportingText = { Text("${value.text.length} / 2048") },
                )
                Hint("将作为书签备注同步到当前账号。")
                error?.let { Hint(it, color = colors.error) }
            }
        },
        confirmButton = {
            TextButton(
                {
                    if (!busy) {
                        busy = true
                        val note = value.text.trim()
                        scope.launch {
                            attempt { save(note) }
                                .onSuccess {
                                    close()
                                    r.notice("书签已保存")
                                }
                                .onFailure { error = it.explain() }
                            busy = false
                        }
                    }
                },
                enabled = !busy && value.text.isNotBlank(),
            ) {
                Text(if (busy) "保存中" else "保存")
            }
        },
        dismissButton = { TextButton(::dismiss) { Text("取消") } },
    )
    LaunchedEffect(Unit) {
        withFrameNanos {}
        focus.requestFocus()
    }
    if (confirm) Confirm("放弃当前修改", "这次输入的文字还没有保存。", "放弃", { confirm = false }, close)
}

private val SavedMark.exportId
    get() = "$bookId/$id"

internal class NoteExport : ViewModel() {
    var pending: List<ListeningExcerpt> = emptyList()
    var selection by mutableStateOf<Set<String>>(emptySet())
    var choosing by mutableStateOf(false)

    fun close() {
        choosing = false
        selection = emptySet()
    }
}

@Composable
internal fun ExportNotesButton(notes: List<SavedMark>, names: Map<String, Book>) {
    val r = reader
    val resolver = LocalContext.current.contentResolver
    val task = viewModel<NoteExport>()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
            uri: Uri? ->
            val selected = task.pending
            task.pending = emptyList()
            if (uri != null && selected.isNotEmpty()) {
                task.close()
                r.vm.launch("已导出 ${selected.size} 条笔记") {
                    withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        val stream = resolver.openOutputStream(uri, "wt") ?: error("无法保存到所选位置")
                        stream.bufferedWriter(Charsets.UTF_8).use {
                            it.write(renderExcerpts(selected))
                        }
                    }
                }
            } else if (uri != null) r.notice("所选内容已变化，请重新选择")
        }
    Action(Icons.Outlined.FileDownload, "导出笔记", enabled = notes.isNotEmpty()) {
        task.selection = notes.mapTo(mutableSetOf()) { it.exportId }
        task.choosing = true
    }
    if (task.choosing)
        Sheet("导出听书笔记", task::close) {
            val chosen = notes.filter { it.exportId in task.selection }
            Hint("导出明文笔记，请妥善保管。")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("已选 ${chosen.size} / ${notes.size} 条", Modifier.weight(1f))
                TextButton({
                    task.selection =
                        if (chosen.size == notes.size) emptySet()
                        else notes.mapTo(mutableSetOf()) { it.exportId }
                }) {
                    Text(if (chosen.size == notes.size) "取消全选" else "全选")
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(notes, key = { it.bookId + it.id }) { mark ->
                    val checked = mark.exportId in task.selection
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                task.selection =
                                    if (checked) task.selection - mark.exportId
                                    else task.selection + mark.exportId
                            }
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, null)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                mark.note.orEmpty(),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Hint(
                                "${names[mark.bookId]?.title ?: mark.bookTitle ?: "书签"}  ·  ${clock(mark.bookMs)}",
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            ReaderButton(
                {
                    task.pending = chosen.map { mark ->
                        ListeningExcerpt(
                            mark.bookId,
                            names[mark.bookId]?.title ?: mark.bookTitle ?: "未命名书籍",
                            mark.chapterTitle,
                            mark.bookMs,
                            mark.note.orEmpty(),
                        )
                    }
                    runCatching { picker.launch("Audnext-听书笔记-${LocalDate.now()}.txt") }
                        .onFailure {
                            task.pending = emptyList()
                            r.notice("没有可用的文件选择器")
                        }
                },
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                enabled = chosen.isNotEmpty(),
            ) {
                Text("选择保存位置")
            }
        }
}
