package com.audnext.reader

import com.audnext.reader.playback.LevelHistory
import com.audnext.reader.playback.reflectionLevel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class OutputLevelsTest {
    private fun pcm(count: Int, amplitude: Int) =
        ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder()).apply {
            repeat(count) { putShort(amplitude.toShort()) }
            flip()
        }

    @Test
    fun readsOnlyTheWindowAndNeverConsumesOrChangesPcm() {
        val samples = pcm(2500, 0)
        for (i in 40 until 2440) samples.putShort(2 * i, Short.MIN_VALUE)
        samples.position(80)
        samples.limit(4880)
        val level = LevelHistory()
        level.read(samples, 48000, 2, 1f, 100L)
        assertEquals(255L, level.current(100L))
        assertEquals(80, samples.position())
        assertEquals(4880, samples.limit())
        assertEquals(pcm(2400, Short.MIN_VALUE.toInt()), samples)
    }

    @Test
    fun historyIsIndependentOfDecoderChunksAndDropsPartialWindowsOnFlush() {
        val split = LevelHistory()
        val mono = LevelHistory()
        for (value in 1..8) {
            val amplitude = value * 1000
            split.read(pcm(181, amplitude), 16000, 2, 1f, 2000L)
            split.read(pcm(619, -amplitude), 16000, 2, 1f, 2000L)
            mono.read(pcm(400, amplitude), 16000, 1, 1f, 2000L)
        }
        assertEquals(mono.current(2001L), split.current(2001L))
        assertTrue((split.current(2001L) and 255L) > (split.current(2001L) ushr 56))
        split.read(pcm(700, 32767), 16000, 2, 1f, 2010L)
        split.reset()
        split.read(pcm(100, 32767), 16000, 2, 1f, 2020L)
        assertEquals(0L, split.current(2020L))
    }

    @Test
    fun silenceMuteTimeoutAndAChangeOfListenerCannotLeaveAGlow() {
        val level = LevelHistory()
        level.read(pcm(200, 0), 8000, 1, 1f, 1L)
        level.read(pcm(200, 32767), 8000, 1, 0f, 2L)
        assertEquals(0L, level.current(2L))
        level.read(pcm(200, 5000), 8000, 1, 1f, 3L)
        val normal = level.current(3L)
        assertTrue(normal > 0)
        level.read(pcm(200, 5000), 8000, 1, .5f, 4L)
        assertTrue((level.current(4L) and 255L) < normal)
        assertEquals(0L, level.current(400_000_004L))
        level.read(pcm(200, 0), 8000, 1, 1f, 400_000_005L)
        assertEquals(0L, level.current(400_000_005L))
        level.read(pcm(200, 32767), 8000, 1, 1f, 400_000_006L)
        level.read(pcm(200, 32767), 8000, 1, 0f, 400_000_007L)
        assertEquals(0L, level.current(400_000_007L))
        assertEquals(0L, LevelHistory().current(4L))
    }

    @Test
    fun peaksAreBoundedAndRecentSamplesCarryMoreWeight() {
        assertEquals(0f, reflectionLevel(0L), .0001f)
        assertEquals(1f, reflectionLevel(-1L), .0001f)
        assertTrue(reflectionLevel(255L) > reflectionLevel(255L shl 56))
        assertTrue(reflectionLevel(255L) < .5f)
        assertEquals(0f, reflectionLevel(0x0101010101010101L), .001f)
    }
}
