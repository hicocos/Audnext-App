package com.audnext.reader.feature

import android.net.Network
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.LocalHttp
import com.audnext.reader.data.explain

@Composable
internal fun InsecureLabel() {
    val ink = if (colors.surface.luminance() < .4f) Color(0xFFFFB46D) else Color(0xFF984400)
    Surface(color = ink.copy(alpha = .10f), shape = round) {
        Text(
            "未加密",
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = ink,
        )
    }
}

private class PendingSite(val site: LocalHttp<Network>, val proceed: () -> Unit)

/** Gate both new addresses and saved sessions before even fetching the public site rules. */
@Composable
internal fun rememberSiteConsent(vm: ReaderModel): (String, () -> Unit) -> Unit {
    var pending by remember(vm) { mutableStateOf<PendingSite?>(null) }
    pending?.let { action ->
        LocalHttpConsent(vm, action.site, { pending = null }) {
            pending = null
            action.proceed()
        }
    }
    return { origin, proceed ->
        val site = vm.connectivity.localSite(origin)
        if (site == null || site.network.value != null) proceed()
        else pending = PendingSite(site, proceed)
    }
}

@Composable
internal fun ReconnectLocalSite(r: Reader) {
    val site = r.connection.localHttp ?: return
    val current by r.vm.connectivity.localNetwork.collectAsStateWithLifecycle()
    val approved by site.network.collectAsStateWithLifecycle()
    LaunchedEffect(r, current) {
        r.requestLocalConsent = current != null && site.network.value == null
    }
    if (r.requestLocalConsent && approved == null) {
        LocalHttpConsent(r.vm, site, { r.requestLocalConsent = false }) {
            r.requestLocalConsent = false
        }
    }
}

@Composable
private fun LocalHttpConsent(
    vm: ReaderModel,
    site: LocalHttp<Network>,
    dismiss: () -> Unit,
    proceed: () -> Unit,
) {
    val network by vm.connectivity.localNetwork.collectAsStateWithLifecycle()
    val candidate = network
    // A check mark cannot survive a network change, a different site or a recreated dialog.
    var accepted by remember(site, candidate) { mutableStateOf(false) }
    var error by remember(site, candidate) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = dismiss,
        icon = { ReaderIcon(R.drawable.ic_shield, null, tint = colors.error) },
        title = { Text("此连接未加密") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(site.origin, fontWeight = FontWeight.Bold)
                Text("HTTP 会明文传输密码、登录凭据和收听记录，同一网络中的其他人可能截获或篡改这些内容。")
                if (candidate == null) {
                    Text("请连接可信的 Wi-Fi 或有线网络后再试。", color = colors.error)
                } else {
                    val rememberWifi = remember(candidate) { vm.connectivity.canRemember(candidate) }
                    Text(
                        if (rememberWifi)
                            "本次 Wi-Fi 连接期间，重新打开应用无需再次确认。断开重连、换网或重启手机后需重新确认。"
                        else "本次确认仅在当前网络和应用运行期间有效。"
                    )
                    Row(
                        Modifier.fillMaxWidth().toggleable(accepted, role = Role.Checkbox) { accepted = it }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(accepted, onCheckedChange = null)
                        Spacer(Modifier.width(10.dp))
                        Text("我已了解风险，允许在当前网络连接此站点")
                    }
                }
                error?.let { Text(it, color = colors.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = candidate != null && accepted,
                onClick = {
                    if (candidate != null && accepted) {
                        try {
                            site.approve(candidate)
                        } catch (e: Exception) {
                            accepted = false
                            error = e.explain()
                            return@TextButton
                        }
                        proceed()
                    }
                },
            ) { Text("继续连接") }
        },
        dismissButton = { TextButton(dismiss) { Text("取消") } },
    )
}
