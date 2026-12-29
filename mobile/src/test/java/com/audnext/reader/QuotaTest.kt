package com.audnext.reader

import com.audnext.reader.data.ApiFailure
import com.audnext.reader.data.explain
import com.audnext.reader.data.http
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class QuotaTest {
    // Pass real site error shapes through the same response interceptor as a signed-in client.
    private fun quota(details: String, retry: String? = null): ApiFailure {
        val origin = "https://reader.test"
        val client =
            http(origin, null).newBuilder().addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .apply { if (retry != null) header("Retry-After", retry) }
                    .body(
                        """{"code":"QUOTA_EXCEEDED","details":$details}""".toResponseBody()
                    )
                    .build()
            }.build()
        return assertThrows(ApiFailure::class.java) {
            client.newCall(Request.Builder().url("$origin/api/v1/site").build()).execute().close()
        }
    }

    @Test
    fun quotaMessagesDistinguishSlotsFromRateLimits() {
        val full = quota("""{"reason":"devices","limit":2,"inactive_devices":[]}""", "1")
        assertEquals("QUOTA_EXCEEDED", full.code)
        assertTrue(full.explain().contains("替换已退出的设备"))
        assertFalse(full.explain().contains("1 秒"))
        assertTrue(quota("""{"reason":"active_downloads"}""", "4").explain().contains("下载名额"))
        assertTrue(quota("""{"reason":"active_playback"}""", "3").explain().contains("播放名额"))
        assertTrue(ApiFailure(409, "DOWNLOAD_NOT_READY").explain().contains("单集"))
    }

    @Test
    fun feedbackTimesRoundUpAndSupportSitesWithoutTheHeader() {
        val details = """{"reason":"feedback","limit":10,"retry_after_seconds":3601}"""
        assertTrue(quota(details).explain().contains("1 小时 1 分钟"))
        assertTrue(quota(details, "86400").explain().contains("24 小时后重试"))
        assertTrue(quota(details, "61").explain().contains("2 分钟"))
        assertTrue(quota(details, "60").explain().contains("1 分钟"))
        assertTrue(quota(details, "59").explain().contains("59 秒"))
        assertEquals("请求频繁，请在 2 秒后重试", quota("null", "2").explain())
    }
}
