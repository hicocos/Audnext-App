@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.audnext.reader.domain.SoundEffect
import java.nio.ByteBuffer

internal class SoundRenderersFactory(context: Context, private val levels: OutputLevels) :
    DefaultRenderersFactory(context) {
    @Volatile var effect = SoundEffect.ORIGINAL

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioProcessors(arrayOf(SoundEffectProcessor(levels) { effect }))
            .build()
}

/** Keep the PCM stage available for live changes. Only the playback thread owns its history. */
internal class SoundEffectProcessor(
    private val levels: OutputLevels? = null,
    private val selection: () -> SoundEffect,
) : BaseAudioProcessor() {
    private var effects: PcmEffects? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (
            inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
                inputAudioFormat.channelCount in 1..2 &&
                inputAudioFormat.sampleRate in 8000..192000
        )
            inputAudioFormat
        else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        // A seek, track boundary or format change must discard all echoes and level estimates.
        levels?.observer?.reset()
        effects =
            if (isActive) PcmEffects(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
            else null
    }

    override fun onReset() {
        levels?.observer?.reset()
        effects = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 may poll with EMPTY_BUFFER, also the initial storage in BaseAudioProcessor.
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining())
        requireNotNull(effects).process(inputBuffer, output, selection())
        output.flip()
        levels
            ?.observer
            ?.read(
                output,
                inputAudioFormat.sampleRate,
                inputAudioFormat.channelCount,
                levels.gain,
                System.nanoTime(),
            )
    }
}
