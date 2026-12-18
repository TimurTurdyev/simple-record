package dev.timurt.simplerecord.transcription.voice

import android.content.Context
import android.net.Uri
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.timurt.simplerecord.transcription.audio.CallAudioReader
import dev.timurt.simplerecord.transcription.audio.CallAudioReader.Companion.TARGET_RATE
import dev.timurt.simplerecord.transcription.engine.SpeechStream
import dev.timurt.simplerecord.transcription.model.SpeechModel

/**
 * Prints of the other side's voice from calls recorded with each side in its own channel. Runs in the `:asr`
 * process; holds about 40 MB while open.
 */
class VoicePrints(private val context: Context, model: SpeechModel) : AutoCloseable {
    private val extractor = SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model = model.single.path, numThreads = 2))
    private val reader = CallAudioReader(context)

    /** The right channel's speech of the split parts, cut into pieces and averaged; null when there is too little. */
    fun of(parts: List<Uri>): Pair<FloatArray, Double>? {
        val speech = ArrayList<FloatArray>()
        for (uri in parts) {
            if (!reader.isSplit(uri)) continue
            val vad = newVad()
            try {
                val frame = FloatArray(SpeechStream.VAD_WINDOW)
                var filled = 0
                reader.read(uri, channel = CallAudioReader.Channel.Right) { chunk ->
                    for (s in chunk) {
                        frame[filled++] = s
                        if (filled == frame.size) {
                            vad.acceptWaveform(frame.copyOf())
                            filled = 0
                            while (!vad.empty()) {
                                speech += vad.front().samples
                                vad.pop()
                            }
                        }
                    }
                    true
                }
                vad.flush()
                while (!vad.empty()) {
                    speech += vad.front().samples
                    vad.pop()
                }
            } finally {
                vad.release()
            }
        }
        val all = FloatArray(speech.sumOf { it.size })
        var at = 0
        for (s in speech) {
            s.copyInto(all, at)
            at += s.size
        }
        val seconds = all.size.toDouble() / TARGET_RATE
        if (seconds < VoiceCheck.MIN_OWN_SECONDS) return null
        val sum = FloatArray(extractor.dim())
        var pieces = 0
        var from = 0
        while (from + PIECE <= all.size) {
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(all.copyOfRange(from, from + PIECE), TARGET_RATE)
                stream.inputFinished()
                if (extractor.isReady(stream)) {
                    val e = VoiceCheck.normalized(extractor.compute(stream))
                    for (i in sum.indices) sum[i] += e[i]
                    pieces++
                }
            } finally {
                stream.release()
            }
            from += PIECE
        }
        if (pieces == 0) return null
        return VoiceCheck.normalized(sum) to seconds
    }

    private fun newVad() = Vad(
        context.assets,
        VadModelConfig().apply {
            sileroVadModelConfig = SileroVadModelConfig().apply {
                model = "silero_vad.onnx"
                threshold = 0.5f
                minSilenceDuration = 0.3f
                minSpeechDuration = 0.3f
                maxSpeechDuration = 20f
                windowSize = SpeechStream.VAD_WINDOW
            }
            sampleRate = TARGET_RATE
            numThreads = 1
        },
    )

    override fun close() = extractor.release()

    private companion object {
        // The pieces the prints were measured on.
        const val PIECE = TARGET_RATE * 8
    }
}
