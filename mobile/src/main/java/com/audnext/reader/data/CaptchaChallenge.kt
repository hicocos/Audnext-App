package com.audnext.reader.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Only public presentation options and this scene's fresh challenge go to the verification frame.
 */
internal suspend fun PublicApi.captchaOptions(origin: String, scene: String): JsonObject {
    val rules = site().geetest ?: error("站点未开启验证，请重试")
    val config = rules.scenes[scene] ?: error("站点已变更验证设置，请重试")
    val params =
        when (config.mode) {
            "smart" -> Challenge(config.captchaId, "smart")
            "invisible",
            "slide" -> challenge(origin, mapOf("scene" to scene))
            else -> error("暂不支持此验证方式")
        }
    check(params.mode == config.mode && params.captchaId == config.captchaId) {
        "站点已变更验证设置，请重试"
    }
    return buildJsonObject {
        put("mode", params.mode)
        putJsonObject("options") {
            put("captchaId", params.captchaId)
            put("product", "bind")
            put("protocol", "https://")
            if (params.mode != "smart") {
                // Pass the server's signed value verbatim. Never fall back to the default mode.
                check(!params.riskType.isNullOrBlank()) { "站点未返回验证参数，请重试" }
                put("riskType", params.riskType)
            }
            if (rules.language != "auto") put("language", rules.language)
            put("timeout", rules.timeoutMs)
            put("hideSuccess", params.mode == "invisible" || rules.hideSuccess)
            putJsonObject("mask") { put("outside", rules.outsideClose) }
        }
    }
}

private val proofFields = setOf("lot_number", "captcha_output", "pass_token", "gen_time")

internal fun JsonObject.isCaptchaProof(): Boolean =
    keys == proofFields &&
        values.all { it is JsonPrimitive && it.isString && it.content.isNotBlank() }
