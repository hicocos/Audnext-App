package com.audnext.reader.playback

import com.audnext.reader.domain.SoundEffect
import java.nio.ByteBuffer
import kotlin.math.*

/** One input frame always produces one output frame, including during a preset change. */
internal class PcmEffects(private val sampleRate: Int, channels: Int) {
    private val stereo = channels == 2
    private val frameBytes = channels * 2
    private val fadeFrames = sampleRate / 100 // 10 ms through the dry signal
    private var gainFrames = 0
    private var active: Preset? = null

    fun process(input: ByteBuffer, output: ByteBuffer, selection: SoundEffect) {
        while (input.remaining() >= frameBytes) {
            if (active == null) {
                if (selection == SoundEffect.ORIGINAL) break
                active = Preset(selection, sampleRate, stereo)
            }
            val preset = requireNotNull(active)
            val left = input.short / 32768.0
            val right = if (stereo) input.short / 32768.0 else left
            preset.render(left, right)
            if (preset.effect == selection) {
                if (gainFrames < fadeFrames) gainFrames++
            } else if (--gainFrames == 0) active = null
            val wet = gainFrames.toDouble() / fadeFrames
            output.putShort(mix(left, preset.left, wet))
            if (stereo) output.putShort(mix(right, preset.right, wet))
        }
        // Bulk copy in original mode, including samples at both limits of signed PCM.
        if (input.hasRemaining()) output.put(input)
    }

    private fun mix(dry: Double, processed: Double, wet: Double): Short {
        // Soft knee above -1.5 dBFS. Avoid folding a boosted positive peak into a negative sample.
        val excess = abs(processed) - .84
        val limited =
            if (excess <= 0) processed else sign(processed) * (.84 + .16 * excess / (.16 + excess))
        val sample = dry + wet * (limited - dry)
        return (sample * 32768).roundToInt().coerceIn(-32768, 32767).toShort()
    }
}

private class Preset(val effect: SoundEffect, rate: Int, stereo: Boolean) {
    private val first = Channel(effect, rate, false)
    private val second = if (stereo) Channel(effect, rate, true) else null
    private val dynamics =
        when (effect) {
            SoundEffect.LEVEL,
            SoundEffect.QUIET,
            SoundEffect.SLEEP -> Dynamics(effect, rate)
            else -> null
        }
    private val width =
        when (effect) {
            SoundEffect.FOCUS -> .26
            SoundEffect.WIDE -> 1.5
            else -> 1.0
        }
    var left = 0.0
    var right = 0.0

    fun render(l: Double, r: Double) {
        val side = (l - r) * .5 * (width - 1)
        val a = first.process(l + side)
        val b = second?.process(r - side) ?: a
        // Link gain across channels so a sound on one side cannot move the stereo image.
        val gain = dynamics?.gain(max(abs(a), abs(b))) ?: 1.0
        left = a * gain
        right = b * gain
    }
}

private class Dynamics(private val effect: SoundEffect, rate: Int) {
    private val release = exp(-1.0 / (rate * .12))
    private val attack = 1.0 - exp(-1.0 / (rate * .002))
    private val recovery = 1.0 - exp(-1.0 / (rate * .07))
    private var envelope = 0.0
    private var level = 1.0

    fun gain(peak: Double): Double {
        envelope = max(peak, envelope * release)
        val target =
            when (effect) {
                // Soft downward expansion during pauses, with a floor instead of a hard mute.
                SoundEffect.QUIET -> .2 + .8 * ((envelope - .002) / .011).coerceIn(0.0, 1.0)
                SoundEffect.SLEEP -> min(.83, .45 / (.29 + envelope))
                else -> min(1.8, .7 / (.3 + envelope))
            }
        val fast = if (effect == SoundEffect.QUIET) target > level else target < level
        level += (target - level) * if (fast) attack else recovery
        return level
    }
}

private class Channel(effect: SoundEffect, rate: Int, right: Boolean) {
    private val filters =
        when (effect) {
            SoundEffect.CLEAR ->
                arrayOf(highPass(rate, 85), peak(rate, 290, -2.4), peak(rate, 2550, 3.6))
            SoundEffect.SLEEP -> arrayOf(shelf(rate, 2400, highDb = -9.0))
            SoundEffect.QUIET -> arrayOf(highPass(rate, 70))
            SoundEffect.FOCUS ->
                arrayOf(
                    highPass(rate, 125),
                    peak(rate, 1800, 2.6),
                    shelf(rate, 5200, highDb = -5.0),
                )
            SoundEffect.BRIGHT -> arrayOf(shelf(rate, 3700, highDb = 5.0))
            SoundEffect.BASS -> arrayOf(shelf(rate, 145, lowDb = 7.0))
            SoundEffect.WARM -> arrayOf(peak(rate, 205, 3.2), shelf(rate, 3100, highDb = -3.5))
            SoundEffect.SUSPENSE -> arrayOf(shelf(rate, 680, lowDb = 2.0, highDb = -4.0))
            else -> emptyArray()
        }

    private val room =
        when (effect) {
            SoundEffect.WIDE -> Room(rate, right, .13, .0, 13, 19)
            SoundEffect.LIVE -> Room(rate, right, .25, .28, 11, 17, 23, 31)
            SoundEffect.THEATER -> Room(rate, right, .32, .67, 37, 43, 53, 61)
            SoundEffect.VALLEY -> Room(rate, right, .36, .42, 163, 241)
            SoundEffect.SUSPENSE -> Room(rate, right, .29, .57, 73, 127, 181)
            else -> null
        }

    fun process(sample: Double): Double {
        var value = sample
        for (filter in filters) value = filter.process(value)
        return room?.process(value) ?: value
    }
}

/** A biquad in transposed direct form II. Calculate coefficients once per preset and channel. */
private class Filter(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
    private val b0 = b0 / a0
    private val b1 = b1 / a0
    private val b2 = b2 / a0
    private val a1 = a1 / a0
    private val a2 = a2 / a0
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(sample: Double): Double {
        val value = sample * b0 + z1
        z1 = sample * b1 - value * a1 + z2
        z2 = sample * b2 - value * a2
        return value
    }
}

private fun highPass(rate: Int, hz: Int): Filter {
    val omega = 2 * PI * hz / rate
    val alpha = sin(omega) / sqrt(2.0)
    val c = cos(omega)
    return Filter((1 + c) / 2, -1 - c, (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
}

private fun peak(rate: Int, hz: Int, db: Double): Filter {
    val omega = 2 * PI * hz / rate
    val alpha = sin(omega) / 1.6
    val a = 10.0.pow(db / 40)
    val c = -2 * cos(omega)
    return Filter(1 + alpha * a, c, 1 - alpha * a, 1 + alpha / a, c, 1 - alpha / a)
}

private fun shelf(rate: Int, hz: Int, lowDb: Double = 0.0, highDb: Double = 0.0): Filter {
    val k = tan(PI * min(hz.toDouble(), rate * .38) / rate)
    val low = k * 10.0.pow(lowDb / 20)
    val high = 10.0.pow(highDb / 20)
    return Filter(low + high, low - high, 0.0, 1 + k, k - 1, 0.0)
}

/**
 * Damped reflections. Mix the delay lines with an energy-preserving reflection matrix before
 * feedback.
 */
private class Room(
    rate: Int,
    right: Boolean,
    private val wet: Double,
    private val feedback: Double,
    vararg delaysMs: Int,
) {
    private val lines =
        Array(delaysMs.size) { index ->
            // Offset the right reflections slightly, leaving the direct voice centered.
            val ms = delaysMs[index] + if (right) 1.7 else 0.0
            FloatArray((rate * ms / 1000).roundToInt())
        }
    private val positions = IntArray(lines.size)
    private val taps = DoubleArray(lines.size)
    private val damping = 1 - exp(-2 * PI * 4100 / rate)

    fun process(sample: Double): Double {
        var sum = 0.0
        for (i in lines.indices) {
            val delayed = lines[i][positions[i]]
            taps[i] += (delayed - taps[i]) * damping
            sum += taps[i]
        }
        val mean = sum / lines.size
        for (i in lines.indices) {
            val index = positions[i]
            lines[i][index] = (sample + feedback * (2 * mean - taps[i])).toFloat()
            positions[i] = if (index + 1 == lines[i].size) 0 else index + 1
        }
        return sample * (1 - wet * .35) + wet * mean
    }
}
