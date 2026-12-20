package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.Preferences
import com.audnext.reader.domain.SoundEffect
import com.audnext.reader.playback.PcmEffects
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class SoundEffectTest {
    private val rate = 48000

    @Test
    fun frequentChoicesComeFirstAndOriginalHasItsOwnReset() {
        assertEquals(listOf(SoundEffect.BASS, SoundEffect.CLEAR), SoundEffect.presets.take(2))
        assertFalse(SoundEffect.ORIGINAL in SoundEffect.presets)
        assertEquals(13, SoundEffect.presets.size)
    }

    @Test
    fun oldPreferencesAndUnknownKeysPreserveOtherPlaybackChoices() {
        val old = json.decodeFromString<Preferences>("""{"skip_silence":true,"speed":1.25}""")
        assertEquals(SoundEffect.ORIGINAL, old.soundEffect)
        val unknown = old.copy(soundEffectKey = "retired")
        val restored = json.decodeFromString<Preferences>(json.encodeToString(unknown))
        assertEquals(SoundEffect.ORIGINAL, restored.soundEffect)
        assertEquals(1.25f, restored.speed)
        assertTrue(restored.skipSilence)
        SoundEffect.entries.forEach {
            val prefs = restored.copy(soundEffectKey = it.key)
            assertEquals(
                it,
                json.decodeFromString<Preferences>(json.encodeToString(prefs)).soundEffect,
            )
        }
    }

    @Test
    fun originalPreservesEveryPcmValueAndBufferBounds() {
        val source = ShortArray(65536) { it.toShort() }
        val effects = PcmEffects(rate, 2)
        assertArrayEquals(source, process(effects, source, SoundEffect.ORIGINAL))
        process(effects, source, SoundEffect.VALLEY)
        val reverted = process(effects, source, SoundEffect.ORIGINAL)
        assertArrayEquals(
            source.copyOfRange(960, source.size),
            reverted.copyOfRange(960, source.size),
        )
    }

    @Test
    fun allEffectsAreAudibleAndIndependentOfDecoderBufferSizes() {
        val mono = tone(1200, 5000)
        for (channels in 1..2) {
            val pcm = ShortArray(mono.size * channels) { mono[it / channels] }
            val unique = mutableSetOf<Int>()
            for (preset in SoundEffect.entries) {
                val full = process(PcmEffects(rate, channels), pcm, preset)
                assertTrue(preset.label, unique.add(full.contentHashCode()))
                val streaming = PcmEffects(rate, channels)
                val split = 333 * channels
                val first = process(streaming, pcm.copyOf(split), preset)
                val rest = process(streaming, pcm.copyOfRange(split, pcm.size), preset)
                assertArrayEquals(preset.label, full, first + rest)
            }
        }
    }

    @Test
    fun toneAndDynamicsDoWhatTheirLabelsSay() {
        fun gain(effect: SoundEffect, hz: Int, amplitude: Int = 5000): Double {
            val input = tone(hz, amplitude)
            val result = process(PcmEffects(rate, 1), input, effect)
            return rms(result) / rms(input)
        }
        assertTrue(gain(SoundEffect.CLEAR, 2500) > gain(SoundEffect.CLEAR, 300) * 1.5)
        assertTrue(gain(SoundEffect.BASS, 70) > gain(SoundEffect.BASS, 3000) * 1.8)
        assertTrue(gain(SoundEffect.BRIGHT, 8000) > gain(SoundEffect.BRIGHT, 400) * 1.4)
        assertTrue(gain(SoundEffect.WARM, 200) > gain(SoundEffect.WARM, 8000) * 1.5)
        assertTrue(gain(SoundEffect.LEVEL, 500, 2000) > 1.4)
        assertTrue(gain(SoundEffect.LEVEL, 500, 26000) < .8)
        assertTrue(gain(SoundEffect.SLEEP, 7000, 26000) < .5)
        assertTrue(gain(SoundEffect.QUIET, 900, 65) < .35)
        assertTrue(gain(SoundEffect.QUIET, 900, 6000) > .97)
    }

    @Test
    fun focusPreservesCenteredVoiceAndWidthIncreasesSideContent() {
        val voice = tone(1300, 6000)
        fun stereoGain(effect: SoundEffect, phase: Int): Double {
            val samples =
                ShortArray(voice.size * 2) {
                    (voice[it / 2] * if (it % 2 == 0) 1 else phase).toShort()
                }
            return rms(process(PcmEffects(rate, 2), samples, effect)) / rms(samples)
        }
        assertTrue(stereoGain(SoundEffect.FOCUS, 1) > 1)
        assertTrue(stereoGain(SoundEffect.FOCUS, -1) < .4)
        assertTrue(stereoGain(SoundEffect.WIDE, -1) > 1.25)
    }

    @Test
    fun reflectionsUseTimeInMillisecondsAndDoNotAppendFrames() {
        for (hz in listOf(8000, 22050, 44100, 48000, 96000, 192000)) {
            val impulse = ShortArray(hz)
            impulse[hz / 10] = 24000
            val result = process(PcmEffects(hz, 1), impulse, SoundEffect.VALLEY)
            val firstEcho = (hz / 10 + 1 until hz).first { result[it] != 0.toShort() }
            assertEquals(hz / 10 + (.163 * hz).roundToInt(), firstEcho)
            assertTrue(result[firstEcho] > 0)
        }
    }

    @Test
    fun switchingWhilePlayingFadesAndFullScaleBoostCannotWrapAround() {
        val effects = PcmEffects(rate, 1)
        val constant = ShortArray(rate / 10) { 25000 }
        val bass = process(effects, constant, SoundEffect.BASS)
        assertTrue(bass.all { it > 0 })
        assertTrue(bass.last() > 31000)
        val next = process(effects, constant, SoundEffect.CLEAR)
        assertTrue(abs(next.first() - bass.last()) < 100)
        assertEquals(0, next.last().toInt())
        assertTrue(next.asSequence().zipWithNext { a, b -> abs(b - a) }.max() < 300)
    }

    private fun tone(hz: Int, amplitude: Int) =
        ShortArray(rate / 2) { (amplitude * sin(2 * PI * hz * it / rate)).roundToInt().toShort() }

    private fun rms(samples: ShortArray): Double {
        val start = samples.size * 3 / 4
        return sqrt(
            (start until samples.size).sumOf { samples[it].toDouble().pow(2) } /
                (samples.size - start)
        )
    }

    private fun process(effects: PcmEffects, pcm: ShortArray, preset: SoundEffect): ShortArray {
        val input = ByteBuffer.allocateDirect(pcm.size * 2 + 8).order(ByteOrder.nativeOrder())
        input.position(4)
        input.asShortBuffer().put(pcm)
        input.limit(input.capacity() - 4)
        val output = ByteBuffer.allocateDirect(input.remaining()).order(ByteOrder.nativeOrder())
        effects.process(input, output, preset)
        assertFalse(input.hasRemaining())
        assertFalse(output.hasRemaining())
        output.flip()
        return ShortArray(pcm.size).also { output.asShortBuffer().get(it) }
    }
}
