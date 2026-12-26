@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SelectionContainer { Hint(link.address(), Modifier.padding(vertical = 10.dp)) }
                }
                CopyBookLink(link.address())
            }
            Hint(
                if (r.connection.localHttp != null) "链接包含内网地址，仅在可信局域网中用浏览器打开。"
                else "仅本站有权限的账号可打开。"
            )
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
internal fun CopyBookLink(url: String) {
    val context = LocalContext.current
    val r = reader
    var copies by remember(url) { mutableIntStateOf(0) }
    val copied = copies != 0
    val motion = glass.animate
    LaunchedEffect(copies, url) {
        if (copied) {
            delay(2200)
            copies = 0
        }
    }
    IconButton(
        onClick = {
            runCatching {
                val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                clipboard.setPrimaryClip(ClipData.newPlainText("Audnext 书籍链接", url))
            }
                .onSuccess { copies++ }
                .onFailure { r.notice("复制失败，可长按链接复制") }
        },
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        AnimatedContent(
            targetState = copied,
            transitionSpec = {
                if (motion)
                    (scaleIn(tween(170), initialScale = .65f) + fadeIn(tween(155))) togetherWith
                        (scaleOut(tween(115), targetScale = .65f) + fadeOut(tween(105)))
                else EnterTransition.None togetherWith ExitTransition.None
            },
            label = "复制链接",
        ) { success ->
            Icon(
                androidx.compose.ui.res.painterResource(
                    if (success) R.drawable.ic_check else R.drawable.ic_copy
                ),
                if (success) "已复制链接" else "复制链接",
                tint = if (success) colors.primary else colors.onSurfaceVariant,
            )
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
