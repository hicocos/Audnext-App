package com.audnext.reader.data

import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * A validated download can cover a transport outage, never a permission, quota or TLS failure. Media3 and OkHttp wrap
 * some connectivity errors in several layers of exceptions.
 */
internal fun Throwable.transportUnavailable(): Boolean {
    val causes = generateSequence(this) { it.cause }.take(16).toList()
    if (causes.any { it is SSLException || it is java.security.cert.CertificateException }) return false
    val api = causes.filterIsInstance<ApiFailure>().firstOrNull()
    if (api != null) return api.status in setOf(408, 502, 503, 504)
    return causes.any { it is UnknownHostException || it is SocketException || it is InterruptedIOException }
}

internal const val METERED_STREAM_NOTICE = "计费网络下已暂停在线播放。请连接非计费网络或调整流量设置。"

internal fun DownloadRow.canSubstitute(versionId: String?, now: Long = System.currentTimeMillis()) =
    valid(now) && version.isNotBlank() && (versionId == null || versionId == version)
