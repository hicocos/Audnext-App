@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

@Composable
fun ShareBook(book: Book, at: Long?, close: () -> Unit) {
    val r = reader
    val context = LocalContext.current
    var include by rememberSaveable { mutableStateOf(at != null) }
    val link =
        BookLink(r.connection.site, book.itemId, if (include) at else null, book.mediaVersionId)
    Sheet("分享书籍", close) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(book.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            if (at != null && book.mediaVersionId != null) {
                SwitchRow("附带当前进度", include, clock(at)) { include = it }
            }
            SelectionContainer {
                Hint(link.address(), Modifier.padding(vertical = 10.dp))
            }
            Hint("仅本站有权限的账号可打开。")
            ReaderButton(
                {
                    val intent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, book.title)
                            putExtra(Intent.EXTRA_TEXT, link.address())
                        }
                    close()
                    context.startActivity(Intent.createChooser(intent, "分享书籍"))
                },
                Modifier.fillMaxWidth().padding(top = 14.dp),
            ) {
                Text("选择分享方式")
            }
        }
    }
}

@Composable
fun LinkDestination() {
    val r = reader
    val shared by r.vm.incoming.collectAsStateWithLifecycle()
    val value = shared ?: return
    var switching by remember(value) { mutableStateOf(false) }
    if (switching) return
    if (value.origin == r.connection.site) {
        LaunchedEffect(value, r) {
            r.sharedBook = value
            r.go("book/${value.item}")
            r.vm.incoming.value = null
        }
    } else {
        Confirm(
            "来自另一站点的书籍",
            "这本书属于 ${value.origin}，请核对站点地址并使用对应账号登录。",
            "切换站点",
            { r.vm.incoming.value = null },
        ) {
            switching = true
            r.vm.incoming.value = value
            r.vm.leave(true)
        }
    }
}
