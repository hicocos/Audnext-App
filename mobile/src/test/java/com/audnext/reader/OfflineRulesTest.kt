package com.audnext.reader

import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.feature.needsCheck
import com.audnext.reader.feature.sortedDownloads
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.*
import org.junit.Test

class OfflineRulesTest {
    private val saved =
        DownloadRow(
            "owner",
            "book",
            "v1",
            "{}",
            DownloadRow.READY,
            bytes = 1L,
            checkedAt = 1_500L,
            validUntil = 9_000L,
        )

    @Test
    fun onlyCurrentAuthorizedDownloadsCoverAConnectionFailure() {
        assertFalse(saved.canSubstitute("v1", 1_499L))
        assertTrue(saved.canSubstitute("v1", 1_500L))
        assertFalse(saved.canSubstitute("v2", 2_000L))
        assertFalse(saved.canSubstitute("v1", 9_000L))
        assertFalse(saved.copy(status = DownloadRow.DENIED).canSubstitute("v1", 2_000L))
        assertFalse(saved.copy(status = DownloadRow.RUNNING).canSubstitute(null, 2_000L))
    }

    @Test
    fun permissionOrTlsFailuresAreNotTransportFailures() {
        assertTrue(IOException("stream", ConnectException()).transportUnavailable())
        assertTrue(SocketTimeoutException().transportUnavailable())
        assertTrue(ApiFailure(503, "SERVICE_UNAVAILABLE").transportUnavailable())
        for (code in listOf(401, 403, 404, 409, 429)) assertFalse(ApiFailure(code, "REJECTED").transportUnavailable())
        assertFalse(IOException(SSLHandshakeException("certificate")).transportUnavailable())
    }

    @Test
    fun downloadOrderAndWarningHandleNonReadyRows() {
        val paused = saved.copy(bookId = "p", bytes = 100L, status = DownloadRow.PAUSED)
        val later = saved.copy(bookId = "l", bytes = 10L, validUntil = 8L * 24 * 3600 * 1000)
        assertEquals(listOf(paused, later, saved), sortedDownloads(listOf(saved, paused, later), "size"))
        assertEquals(listOf(saved, later, paused), sortedDownloads(listOf(paused, later, saved), "expiry"))
        assertFalse(later.needsCheck(2_000L))
        assertFalse(paused.needsCheck(2_000L))
        assertTrue(saved.needsCheck(2_000L))
    }

    @Test
    fun noteExportKeepsSeparateEditionsAndOmitsTechnicalIds() {
        val text =
            renderExcerpts(
                listOf(
                    ListeningExcerpt("first-id", "夜航", "尾声", 65_000L, "结尾"),
                    ListeningExcerpt("first-id", "夜航", "第一章", 10_000L, "上段\n下段"),
                    ListeningExcerpt("second-id", "夜航", null, 5_000L, "不同版本"),
                )
            )
        assertTrue(text.contains("2 本书，3 条记录"))
        assertTrue(text.indexOf("[00:10]") < text.indexOf("[01:05]"))
        assertTrue(text.contains("上段\n下段"))
        assertFalse("first-id" in text)
    }
}
