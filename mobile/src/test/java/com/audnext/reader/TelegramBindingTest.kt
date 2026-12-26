package com.audnext.reader

import com.audnext.reader.data.ApiFailure
import com.audnext.reader.data.loginCodeAfterFailure
import com.audnext.reader.data.telegramBindingCode
import org.junit.Assert.*
import org.junit.Test

class TelegramBindingTest {
    private val formatted = "abcd-2345-6efg"

    @Test
    fun onlyAccountSpecificChallengeOpensTheField() {
        assertEquals("", loginCodeAfterFailure(null, ApiFailure(403, "TELEGRAM_BINDING_REQUIRED")))
        for (failure in
            listOf(
                ApiFailure(401, "UNAUTHENTICATED"),
                ApiFailure(403, "GEETEST_REQUIRED"),
                ApiFailure(403, "TELEGRAM_COMMUNITY_REQUIRED"),
                ApiFailure(422, "TELEGRAM_PROOF_INVALID"),
                ApiFailure(503, "TELEGRAM_BINDING_REQUIRED"),
            )) {
            assertNull(loginCodeAfterFailure(null, failure))
        }
    }

    @Test
    fun discardConsumedProofButKeepItAcrossCaptchaAndCommunityChecks() {
        assertNull(loginCodeAfterFailure(formatted, ApiFailure(409, "TELEGRAM_ALREADY_BOUND")))
        assertNull(loginCodeAfterFailure(formatted, ApiFailure(401, "UNAUTHENTICATED")))
        assertEquals(
            "",
            loginCodeAfterFailure(formatted, ApiFailure(422, "TELEGRAM_PROOF_INVALID")),
        )
        for (failure in
            listOf(
                ApiFailure(403, "GEETEST_REQUIRED"),
                ApiFailure(403, "TELEGRAM_COMMUNITY_REQUIRED"),
                ApiFailure(503, "TELEGRAM_COMMUNITY_UNAVAILABLE"),
                ApiFailure(409, "STATE_CONFLICT"),
            )) {
            assertEquals(formatted, loginCodeAfterFailure(formatted, failure))
        }
    }

    @Test
    fun acceptAllTwelveCharactersFromTheBotsDisplayAndCopyButton() {
        for (input in listOf(formatted, "ABCD23456EFG", " abcd 2345\t6efg\n")) {
            assertEquals("ABCD23456EFG", telegramBindingCode(input))
        }
        for (bad in
            listOf("", formatted.take(12), formatted + "A", "ABCD-2345-60IG", "TG-$formatted")) {
            assertThrows(IllegalArgumentException::class.java) { telegramBindingCode(bad) }
        }
    }
}
