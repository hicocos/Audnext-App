package com.audnext.reader

import androidx.media3.common.Player
import com.audnext.reader.playback.MediaSystem
import com.audnext.reader.playback.playbackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackNotificationsTest {
    @Test
    fun identifiesBrandsAndUsesTheManufacturerForUnknownBrands() {
        val groups =
            mapOf(
                MediaSystem.HYPER_OS to listOf("Xiaomi", "Redmi", "POCO"),
                MediaSystem.OPLUS to listOf("OPPO", "OnePlus", "realme", "OPLUS"),
                MediaSystem.ORIGIN_OS to listOf("vivo", "iQOO"),
                MediaSystem.MAGIC_OS to listOf("HONOR"),
                MediaSystem.HUAWEI to listOf("HUAWEI"),
                MediaSystem.ONE_UI to listOf("Samsung"),
            )
        groups.forEach { (system, names) ->
            names.forEach { name ->
                assertEquals(name, system, MediaSystem.identify(" $name ", "unknown"))
                assertEquals(name, system, MediaSystem.identify("", name))
            }
        }
        assertEquals(MediaSystem.MAGIC_OS, MediaSystem.identify("HONOR", "HUAWEI"))
        assertEquals(MediaSystem.ANDROID, MediaSystem.identify("Android", "Google"))
    }

    @Test
    fun clearsStatusOnPauseInterruptionStopAndCompletion() {
        assertEquals("收听中", playbackStatus(Player.STATE_READY, true, false))
        assertEquals("缓冲中", playbackStatus(Player.STATE_BUFFERING, true, false))
        for (state in listOf(Player.STATE_READY, Player.STATE_BUFFERING)) {
            assertNull(playbackStatus(state, false, false))
            assertNull(playbackStatus(state, true, true))
        }
        assertNull(playbackStatus(Player.STATE_IDLE, true, false))
        assertNull(playbackStatus(Player.STATE_ENDED, true, false))
    }
}
