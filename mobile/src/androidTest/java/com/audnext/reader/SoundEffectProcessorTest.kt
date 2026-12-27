@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.audnext.reader.domain.SoundEffect
import com.audnext.reader.playback.LevelHistory
import com.audnext.reader.playback.OutputLevels
import com.audnext.reader.playback.SoundEffectProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundEffectProcessorTest {
    private val format = AudioFormat(48000, 1, C.ENCODING_PCM_16BIT)

    @Test
    fun lightReadsThePostEffectBufferWithoutChangingItAndClearsOnSeek() {
        val levels = OutputLevels()
        val history = LevelHistory()
        val observed = SoundEffectProcessor(levels) { SoundEffect.BASS }
        val reference = SoundEffectProcessor { SoundEffect.BASS }
        for (processor in listOf(reference, observed)) {
            processor.configure(format)
            processor.flush(StreamMetadata.DEFAULT)
        }
        fun render() {
            val pcm = ByteBuffer.allocateDirect(4800).order(ByteOrder.nativeOrder())
            while (pcm.hasRemaining()) pcm.putShort(4800)
            pcm.flip()
            reference.queueInput(pcm)
            pcm.rewind()
            observed.queueInput(pcm)
            assertEquals(reference.output, observed.output)
        }
        render()
        assertEquals(0L, history.current(System.nanoTime()))
        levels.observer = history
        render()
        assertTrue(history.current(System.nanoTime()) > 0)
        observed.flush(StreamMetadata.DEFAULT)
        assertEquals(0L, history.current(System.nanoTime()))
        levels.observer = null
        reference.flush(StreamMetadata.DEFAULT)
        render()
        assertEquals(0L, history.current(System.nanoTime()))
    }

    @Test
    fun emptyPollBeforeFirstFrameAndLiveSelection() {
        var effect = SoundEffect.ORIGINAL
        val processor = SoundEffectProcessor { effect }
        assertEquals(format, processor.configure(format))
        processor.flush(StreamMetadata.DEFAULT)
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())

        val pcm = ByteBuffer.allocateDirect(4800).order(ByteOrder.nativeOrder())
        while (pcm.hasRemaining()) pcm.putShort(5000)
        pcm.flip()
        processor.queueInput(pcm)
        assertFalse(pcm.hasRemaining())
        pcm.rewind()
        assertEquals(pcm, processor.output)
        effect = SoundEffect.BASS
        processor.queueInput(pcm)
        val result = processor.output
        assertEquals(pcm.limit(), result.remaining())
        assertTrue(result.getShort(result.limit() - 2) > 8000)
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
    }

    @Test
    fun seekDiscardsAllPendingEchoesAndUnsupportedFormatsPassThrough() {
        val processor = SoundEffectProcessor { SoundEffect.VALLEY }
        processor.configure(format)
        processor.flush(StreamMetadata.DEFAULT)
        val impulse = ByteBuffer.allocateDirect(4800).order(ByteOrder.nativeOrder())
        impulse.putShort(3000, 20000)
        processor.queueInput(impulse)
        assertTrue(processor.output.getShort(3000) > 0)
        processor.flush(StreamMetadata.Builder().setPositionOffsetUs(1_200_000L).build())
        val silence = ByteBuffer.allocateDirect(48000).order(ByteOrder.nativeOrder())
        processor.queueInput(silence)
        silence.rewind()
        assertEquals(silence, processor.output)
        processor.reset()
        assertFalse(processor.isActive)
        assertSame(
            AudioFormat.NOT_SET,
            processor.configure(AudioFormat(48000, 6, C.ENCODING_PCM_16BIT)),
        )
        assertSame(
            AudioFormat.NOT_SET,
            processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)),
        )
    }
}
