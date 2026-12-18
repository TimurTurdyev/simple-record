package dev.timurt.simplerecord.library.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import dev.timurt.simplerecord.transcription.audio.Downmix
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Stereo to mono for the player, the same way recognition hears it ([Downmix]); mono passes through. */
@OptIn(UnstableApi::class)
class MonoProcessor : BaseAudioProcessor() {
    private var samples = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        val supported = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        if (!supported || inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 1, encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytes = if (float) 4 else 2
        val n = inputBuffer.remaining() / bytes
        if (samples.size < n) samples = FloatArray(n)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        for (i in 0 until n) samples[i] = if (float) input.getFloat() else input.getShort() / 32768f
        val mono = Downmix.toMono(samples, n / 2, 2)
        val out = replaceOutputBuffer(mono.size * bytes)
        for (v in mono) if (float) out.putFloat(v) else out.putShort((v * 32767f).toInt().toShort())
        out.flip()
    }
}
