package com.audnext.reader.update

import com.audnext.reader.core.hex
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*

private const val FEED = "https://api.github.com/repos/$REPOSITORY/releases"
private const val BATCH = 30
private const val MAX_FEED_SIZE = 2048L * 1024
private val updateHosts =
    setOf(
        "api.github.com",
        "github.com",
        "release-assets.githubusercontent.com",
        "objects.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

internal fun acceptsUpdateUrl(url: HttpUrl) =
    url.isHttps &&
        url.port == 443 &&
        url.username.isEmpty() &&
        url.password.isEmpty() &&
        url.host in updateHosts

// This client never receives site cookies, custom trust material, user IDs or playback headers.
internal class UpdateSource {
    private val http =
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(9, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                if (!acceptsUpdateUrl(chain.request().url)) throw IOException("Invalid update host")
                chain.proceed(chain.request())
            }
            .build()

    private suspend fun <T> get(
        url: String,
        timeout: Long,
        read: (ResponseBody, () -> Boolean) -> T,
    ): T = suspendCancellableCoroutine { continuation ->
        val request =
            Request.Builder()
                .url(url)
                .header("User-Agent", "Audnext-Android")
                .header(
                    "Accept",
                    if (url.startsWith(FEED)) "application/vnd.github+json"
                    else "application/octet-stream",
                )
                .build()
        val call = http.newCall(request)
        call.timeout().timeout(timeout, TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (it.code in setOf(429, 403)) throw UpdateError("请稍后再试")
                            if (it.code != 200) throw UpdateError("暂时无法获取更新")
                            read(it.body ?: throw IOException("Empty response")) {
                                continuation.isActive
                            }
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            }
        )
    }

    suspend fun releases(): List<AndroidRelease> {
        val list = mutableListOf<AndroidRelease>()
        for (page in 1..5) {
            val result =
                get("$FEED?per_page=$BATCH&page=$page", 18L) { body, _ ->
                    val source = body.source()
                    if (body.contentLength() > MAX_FEED_SIZE || source.request(MAX_FEED_SIZE + 1))
                        throw UpdateError("更新信息过大")
                    androidReleases(source.readUtf8())
                }
            list.addAll(result.versions)
            if (result.count < BATCH || list.size >= 12) break
        }
        if (list.isEmpty()) throw UpdateError("未获取到安卓版本")
        return list
            .distinctBy { it.version }
            .sortedByDescending { Version.parse(it.version) }
            .take(12)
    }

    suspend fun download(release: AndroidRelease, file: File, progress: (Long) -> Unit) {
        require(release.valid())
        get(release.download, 600L) { body, active ->
            if (body.contentLength() >= 0 && body.contentLength() != release.size)
                throw UpdateError("安装包大小不符")
            savePackage(body.byteStream(), file, release) { bytes ->
                if (!active()) throw IOException("Cancelled")
                progress(bytes)
            }
        }
    }
}

internal fun savePackage(
    input: InputStream,
    file: File,
    release: AndroidRelease,
    progress: (Long) -> Unit,
) {
    require(release.valid())
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var done = 0L
    var last = -1L
    file.outputStream().buffered().use { output ->
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            done += count
            if (done > release.size) throw UpdateError("安装包大小不符")
            digest.update(buffer, 0, count)
            output.write(buffer, 0, count)
            val percent = done * 100 / release.size
            if (percent != last) {
                last = percent
                progress(done)
            }
        }
    }
    if (done != release.size || digest.digest().hex() != release.sha256)
        throw UpdateError("安装包校验失败")
}
