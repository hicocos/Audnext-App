package com.audnext.reader.data

import com.audnext.reader.domain.Account
import com.audnext.reader.domain.AvatarResult
import com.audnext.reader.domain.Site
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

// This only decides whether to present the challenge up front. The server always authorizes.
internal fun Site.verifyBeforeAvatar(account: Account?): Boolean =
    account?.administrator == false && geetest?.scenes?.get("avatar")?.after == 0

internal suspend fun ReaderApi.saveAvatar(jpeg: ByteArray, proof: JsonObject?): AvatarResult {
    val permit = requestAvatar(buildJsonObject { proof?.let { put("geetest", it) } })
    val token = permit.uploadToken
    check(token == null || token.matches(Regex("[A-Za-z0-9_-]{43}"))) {
        "无法确认头像上传权限，请重试"
    }
    return uploadAvatar(token, jpeg.toRequestBody("image/jpeg".toMediaType()))
}
