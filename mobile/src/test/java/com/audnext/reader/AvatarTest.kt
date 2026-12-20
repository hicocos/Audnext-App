package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.feature.captchaPage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AvatarTest {
    private val origin = "https://books.example.org"
    private val proof = buildJsonObject {
        put("lot_number", "number")
        put("captcha_output", "output")
        put("pass_token", "pass")
        put("gen_time", "1700000000")
    }

    private fun site(mode: String) =
        """{"name":"Books","geetest":{"scenes":{"avatar":{"captcha_id":"example","mode":"$mode"}}}}"""

    private fun MockWebServer.publicApi() =
        endpoints<PublicApi>(url("/").toString().removeSuffix("/"), OkHttpClient())

    private fun MockWebServer.readerApi() =
        endpoints<ReaderApi>(url("/").toString().removeSuffix("/"), OkHttpClient())

    @Test
    fun onlyReadersWithAnUnconditionalRuleStartWithAChallenge() {
        val rules = json.decodeFromString<Site>(site("slide"))
        val reader = Account("reader", Limits())
        assertTrue(rules.verifyBeforeAvatar(reader))
        assertFalse(rules.verifyBeforeAvatar(reader.copy(administrator = true)))
        assertFalse(rules.verifyBeforeAvatar(null))
        assertFalse(Site("Books").verifyBeforeAvatar(reader))
        assertFalse(rules.copy(geetest = CaptchaRules()).verifyBeforeAvatar(reader))
    }

    @Test
    fun signedChallengeUsesCurrentAvatarSceneAndOrigin() {
        for ((mode, kind) in listOf("slide" to "slide", "invisible" to "ai")) {
            MockWebServer().use { server ->
                val risk = "$kind|sample|signed"
                server.enqueue(MockResponse().setBody(site(mode)))
                server.enqueue(
                    MockResponse()
                        .setBody("""{"captcha_id":"example","mode":"$mode","risk_type":"$risk"}""")
                )
                val config = runBlocking { server.publicApi().captchaOptions(origin, "avatar") }
                assertEquals("/api/v1/site", server.takeRequest().path)
                val request = server.takeRequest()
                assertEquals("/api/v1/geetest/challenge", request.path)
                assertEquals(origin, request.getHeader("Origin"))
                assertNull(request.getHeader("Cookie"))
                assertEquals("""{"scene":"avatar"}""", request.body.readUtf8())
                val params = config.getValue("options").jsonObject
                assertEquals(mode, config.getValue("mode").jsonPrimitive.content)
                assertEquals(risk, params.getValue("riskType").jsonPrimitive.content)
                assertEquals(
                    mode == "invisible",
                    params.getValue("hideSuccess").jsonPrimitive.boolean,
                )
            }
        }
    }

    @Test
    fun smartModeNeedsNoSignedChallenge() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(site("smart")))
            server.enqueue(MockResponse().setResponseCode(500))
            val config = runBlocking { server.publicApi().captchaOptions(origin, "avatar") }
            assertFalse("riskType" in config.getValue("options").jsonObject)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun missingOrChangedParametersDoNotFallBackToSmart() {
        for (response in
            listOf(
                """{"captcha_id":"example","mode":"slide"}""",
                """{"captcha_id":"example","mode":"smart"}""",
                """{"captcha_id":"changed","mode":"slide","risk_type":"different"}""",
            )) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(site("slide")))
                server.enqueue(MockResponse().setBody(response))
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { server.publicApi().captchaOptions(origin, "avatar") }
                }
            }
        }
    }

    @Test
    fun onlyCompleteProofsAreAcceptedAndOptionsCannotCloseScript() {
        assertTrue(proof.isCaptchaProof())
        assertFalse(JsonObject(proof - "lot_number").isCaptchaProof())
        assertFalse(JsonObject(proof + ("extra" to JsonPrimitive("x"))).isCaptchaProof())
        assertFalse(JsonObject(proof + ("pass_token" to JsonPrimitive(""))).isCaptchaProof())
        assertFalse(JsonObject(proof + ("gen_time" to JsonPrimitive(1))).isCaptchaProof())
        val options = buildJsonObject { put("captchaId", "</script>\u2028") }
        val data = captchaPage("__CHALLENGE__", options)
        assertFalse(data.contains("<"))
        assertEquals(options, json.parseToJsonElement(data))
    }

    @Test
    fun onlyTheUploadReceivesTheJpegAndSingleUsePermit() {
        val token = "a".repeat(43)
        val jpeg = byteArrayOf(-1, -40, -1, -39)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"upload_token":"$token"}"""))
            server.enqueue(MockResponse().setBody("""{"avatar_id":"updated"}"""))
            val result = runBlocking { server.readerApi().saveAvatar(jpeg, proof) }
            assertEquals("updated", result.avatarId)
            val permit = server.takeRequest()
            assertEquals("POST /api/v1/me/avatar/authorize", "${permit.method} ${permit.path}")
            assertEquals(
                buildJsonObject { put("geetest", proof) },
                json.parseToJsonElement(permit.body.readUtf8()),
            )
            assertNull(permit.getHeader("X-Avatar-Upload"))
            val put = server.takeRequest()
            assertEquals("PUT /api/v1/me/avatar", "${put.method} ${put.path}")
            assertEquals("image/jpeg", put.getHeader("Content-Type"))
            assertEquals(token, put.getHeader("X-Avatar-Upload"))
            assertArrayEquals(jpeg, put.body.readByteArray())
        }
    }

    @Test
    fun rejectedVerificationOrInvalidGrantCannotSendTheImage() {
        for (response in
            listOf(
                MockResponse().setResponseCode(422).setBody("""{"code":"GEETEST_MODE"}"""),
                MockResponse().setBody("""{"upload_token":"invalid"}"""),
            )) {
            MockWebServer().use { server ->
                server.enqueue(response)
                server.enqueue(MockResponse().setResponseCode(500))
                assertThrows(Exception::class.java) {
                    runBlocking { server.readerApi().saveAvatar(byteArrayOf(1), proof) }
                }
                assertEquals(1, server.requestCount)
            }
        }
    }
}
