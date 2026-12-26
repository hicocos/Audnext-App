package com.audnext.reader

import com.audnext.reader.data.Profile
import com.audnext.reader.data.deviceKey
import com.audnext.reader.data.selectedSite
import com.audnext.reader.domain.Site
import org.junit.Assert.*
import org.junit.Test

class AccountSelectionTest {
    private val first = Profile("https://one.example.org", Site("One"), "reader", "device", "user")
    private val second = first.copy(siteUrl = "https://two.example.org")

    @Test
    fun rememberedDeviceRequiresTheSameOriginAndExactLoginName() {
        val site = "http://192.168.1.2:8080"
        val key = deviceKey(site, "reader")
        assertEquals(key, deviceKey(site, " reader "))
        assertNotEquals(key, deviceKey(site, "Reader"))
        assertNotEquals(key, deviceKey(site, "someone"))
        assertNotEquals(key, deviceKey("http://192.168.1.2:8081", "reader"))
        assertNotEquals(key, deviceKey("https://192.168.1.2:8080", "reader"))
        assertFalse(key.contains("reader") || key.contains(site))
    }

    @Test
    fun noSiteOrObsoleteSelectionShowsTheConnectionScreen() {
        assertNull(selectedSite(emptyList(), null))
        for (id in listOf(null, "", "device-library", "removed")) {
            assertNull(selectedSite(listOf(first, second), id))
        }
    }

    @Test
    fun restoreRequiresTheExactSiteAccountAndDevice() {
        assertSame(second, selectedSite(listOf(first, second), second.id))
        assertNull(selectedSite(listOf(first), second.id))
        assertNull(selectedSite(listOf(first.copy(deviceId = "other")), first.id))
        assertNull(selectedSite(listOf(first.copy(userId = "other")), first.id))
    }
}
