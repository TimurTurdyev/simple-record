package dev.timurt.simplerecord.transcription.engine

import android.content.Context
import android.net.Uri
import android.os.Process
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.audio.CallAudioReader
import dev.timurt.simplerecord.transcription.audio.CallAudioReader.Companion.TARGET_RATE
import dev.timurt.simplerecord.transcription.model.SpeechModel

/** Speech recognizer plus VAD. Heavy: ~450 MB of RAM while open; call [close] when the queue is empty. */
class Transcriber(private val context: Context, model: SpeechModel, threads: Int, plainModel: SpeechModel? = null) : AutoCloseable {
    private val recognizer = recognizer(model, threads, hotwords = false)

    /**
     * The build without punctuation, when installed: files get their words from it, so it also takes the
     * words to listen for. Live text does without.
     */
    private val plain = plainModel?.takeIf { it.isInstalled() }?.let { recognizer(it, threads, hotwords = true) }

    private fun recognizer(model: SpeechModel, threads: Int, hotwords: Boolean) = OfflineRecognizer(
        null,
        OfflineRecognizerConfig().apply {
            if (hotwords) {
                // Hotwords need beam search. The boost is per letter, so it is far below the default 1.5 that
                // pulls names into every pause; 0.35 was best on the bench.
                decodingMethod = "modified_beam_search"
                hotwordsScore = HOTWORDS_SCORE
            }
            modelConfig = OfflineModelConfig().apply {
                if (hotwords) modelingUnit = "cjkchar"
                transducer = OfflineTransducerModelConfig().apply {
                    encoder = model.encoder.path
                    decoder = model.decoder.path
                    joiner = model.joiner.path
                }
                tokens = model.tokens.path
                modelType = "nemo_transducer"
                numThreads = threads
            }
        },
    )
    private val reader = CallAudioReader(context)


    /**
     * Transcribes the parts of one call on one timeline: part N starts where part N-1 ended. A part with each side
     * of the call in its own channel is read twice, once per side, and its segments say whose they are.
     * Segments ending before [skipUntilMs] of their side were saved by an earlier run and are not recognised again;
     * VAD is deterministic, so it cuts the same segments. Returns false when [shouldStop] stopped it.
     */
    fun transcribe(
        parts: List<Uri>,
        skipUntilMs: (Side?) -> Long,
        /** Stems to listen for, as [Hotwords.join] gives them; empty for none. */
        hotwords: String,
        onSegment: (Segment) -> Unit,
        onProgress: (Double) -> Unit,
        shouldStop: () -> Boolean,
    ): Boolean {
        var lastStopCheck = 0L
        var partStart = 0L
        for ((i, uri) in parts.withIndex()) {
            val sides = if (reader.isSplit(uri)) SPLIT else MIXED
            if (sides === SPLIT) log.d { "part ${i + 1}: each side in its own channel" }
            var length = 0L
            for ((pass, side) in sides.withIndex()) {
                val skipMs = skipUntilMs(side)
                val skipSamples = skipMs * TARGET_RATE / 1000
                val known = if (skipSamples > 0) reader.durationUs(uri)?.let { it * TARGET_RATE / 1_000_000 } else null
                if (known != null && partStart + known + RESUME_LEAD <= skipSamples) {
                    log.d { "part ${i + 1}/${parts.size} ${side ?: "mixed"} already done" }
                    length = known
                    continue
                }
                // VAD may cut a little differently after a resume; keep only words the saved part does not have.
                val emit = { s: Segment ->
                    val fresh = s.words.filter { it.startMs >= skipMs - RESUME_SKEW_MS }
                    if (fresh.isNotEmpty()) onSegment(Segment(fresh.first().startMs, s.endMs, fresh, side))
                }
                val before = pass * length
                // Silero settles within seconds, so starting this far back cuts the same segments as the first run.
                val seekSamples = (skipSamples - partStart - RESUME_LEAD).coerceAtLeast(0)
                var stream: SpeechStream? = null
                var stopped = false
                try {
                    decodeAhead(uri, seekSamples * 1_000_000 / TARGET_RATE, CHANNELS.getValue(side)) { origin, chunk ->
                        val s = stream ?: SpeechStream(recognizer, newVad(), origin, partStart, skipMs, Chunker(CHUNK_SOFT, CHUNK_HARD), CHUNK_IDLE, FILE_SLICING, emit, plain, hotwords).also {
                            stream = it
                            if (origin > 0) log.d { "part ${i + 1}: resuming decode at ${origin / TARGET_RATE} s" }
                        }
                        s.accept(chunk)
                        onProgress((partStart + (before + s.end) / sides.size) / TARGET_RATE.toDouble())
                        val now = System.nanoTime()
                        if (now - lastStopCheck >= STOP_CHECK_NS) {
                            lastStopCheck = now
                            stopped = shouldStop()
                        }
                        !stopped
                    }
                    if (stopped) return false
                    stream?.finish()
                    length = stream?.end ?: 0
                } finally {
                    stream?.close()
                }
            }
            log.d { "part ${i + 1}/${parts.size}: ${length / TARGET_RATE} s" }
            partStart += length
        }
        return true
    }

    /**
     * A stream for audio that arrives as it is recorded. Each VAD segment is recognised on its own as soon as
     * it closes, so a phrase shows up about a second after it is said.
     */
    fun live(emit: (Segment) -> Unit): SpeechStream =
        SpeechStream(recognizer, newVad(), 0, 0, 0, Chunker(0, CHUNK_HARD), LIVE_IDLE, LIVE_SLICING, emit)

    /**
     * Decodes on its own thread a few chunks ahead, so the codec round trips and resampling
     * overlap with recognition instead of adding to it. [consume] gets the part position decoding started at
     * and returns false to stop.
     */
    private fun decodeAhead(uri: Uri, fromUs: Long, channel: CallAudioReader.Channel, consume: (origin: Long, chunk: FloatArray) -> Boolean) {
        val origin = AtomicLong(0)
        val queue = ArrayBlockingQueue<FloatArray>(QUEUE_CHUNKS)
        val cancel = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>()
        val priority = Process.getThreadPriority(Process.myTid())
        val offer = { chunk: FloatArray -> while (!cancel.get() && !queue.offer(chunk, 100, TimeUnit.MILLISECONDS)) Unit }
        val producer = thread(name = "asr-decode") {
            Process.setThreadPriority(priority)
            try {
                reader.read(uri, fromUs, channel, onStart = { origin.set(it * TARGET_RATE / 1_000_000) }) { chunk ->
                    offer(chunk)
                    !cancel.get()
                }
            } catch (e: Throwable) {
                failure.set(e)
            } finally {
                offer(END)
            }
        }
        try {
            while (true) {
                val chunk = queue.take()
                if (chunk === END || !consume(origin.get(), chunk)) break
            }
        } finally {
            cancel.set(true)
            queue.clear()
            producer.join()
        }
        failure.get()?.let { throw it }
    }

    private fun newVad() = Vad(
        context.assets,
        VadModelConfig().apply {
            sileroVadModelConfig = SileroVadModelConfig().apply {
                model = VAD_ASSET
                threshold = 0.35f
                minSilenceDuration = 0.4f
                minSpeechDuration = 0.25f
                maxSpeechDuration = 20f
                windowSize = SpeechStream.VAD_WINDOW
            }
            sampleRate = TARGET_RATE
            numThreads = 1
        },
    )

    override fun close() {
        recognizer.release()
        plain?.release()
    }

    private companion object {
        val log = Logger("Transcriber")
        const val VAD_ASSET = "silero_vad.onnx"
        const val STOP_CHECK_NS = 500_000_000L
        const val RESUME_LEAD = TARGET_RATE * 30L
        const val RESUME_SKEW_MS = 100L
        const val QUEUE_CHUNKS = 64
        val END = FloatArray(0)
        const val HOTWORDS_SCORE = 0.35f
        val MIXED = listOf<Side?>(null)
        val SPLIT = listOf<Side?>(Side.Me, Side.Them)
        val CHANNELS = mapOf(null to CallAudioReader.Channel.Mix, Side.Me to CallAudioReader.Channel.Left, Side.Them to CallAudioReader.Channel.Right)
        const val CHUNK_SOFT = TARGET_RATE * 15L
        const val CHUNK_HARD = TARGET_RATE * 22L
        const val CHUNK_IDLE = TARGET_RATE * 5L
        const val LIVE_IDLE = TARGET_RATE / 10L
        // Measured on 4 hours of meetings and calls: a fifth fewer disagreements with another recognizer.
        val FILE_SLICING = Slicing(padBefore = TARGET_RATE * 2 / 5, padAfter = TARGET_RATE * 3 / 5, overlap = TARGET_RATE * 2, vadGain = true)
        // The next chunk is not known yet when a live one closes, so short pads that never meet.
        val LIVE_SLICING = Slicing(padBefore = TARGET_RATE / 5, padAfter = TARGET_RATE * 3 / 10, overlap = 0, vadGain = true)
    }
}
