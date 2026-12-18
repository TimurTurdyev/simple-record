package dev.timurt.simplerecord.transcription.engine

import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.Vad
import dev.timurt.simplerecord.transcription.audio.CallAudioReader.Companion.TARGET_RATE

/** How a stream cuts speech into pieces for the recognizer; sample counts at 16 kHz. */
data class Slicing(
    val padBefore: Int,
    val padAfter: Int,
    /** Decode this far into a neighbour when a cut falls inside speech; 0 turns it off. */
    val overlap: Int,
    /** Raise quiet speech for VAD only; the recognizer still gets the original samples. */
    val vadGain: Boolean,
)

/**
 * One continuous run of 16 kHz samples through VAD, [chunker] and the recognizer. The stream starts at sample
 * [origin] of its part, the part at [partStart] of the call. Segments ending before [skipUntilMs] are not recognised.
 * Owns [vad].
 */
class SpeechStream(
    private val recognizer: OfflineRecognizer,
    private val vad: Vad,
    origin: Long,
    private val partStart: Long,
    private val skipUntilMs: Long,
    private val chunker: Chunker,
    private val idle: Long,
    private val slicing: Slicing,
    private val emit: (Segment) -> Unit,
    /** A second reading without punctuation; its words win, see [WordMerge]. */
    private val plain: OfflineRecognizer? = null,
    /** Words for [plain] to listen for, see [Hotwords]. */
    private val hotwords: String = "",
) : AutoCloseable {
    /** [next] is where the following chunk starts when it is close enough to matter, null when far or unknown. */
    private class Chunk(val range: LongRange, val next: Long?)

    private val window = SampleWindow(WINDOW_SAMPLES, origin)
    private val base = origin
    private val pending = ArrayDeque<Chunk>()
    private val frame = FloatArray(VAD_WINDOW)
    private var filled = 0
    private val gain = if (slicing.vadGain) VadGain() else null
    private var prevEnd: Long? = null
    /** Last words given out, to drop the same words decoded again at the start of the next chunk. */
    private val recent = ArrayDeque<Word>()

    /** Samples taken so far, counted from the start of the part. */
    val end: Long get() = window.end

    /** VAD hears speech that is not recognised yet. */
    val speaking: Boolean get() = vad.isSpeechDetected()

    fun accept(chunk: FloatArray) {
        window.append(chunk)
        for (s in chunk) {
            frame[filled++] = s
            if (filled == VAD_WINDOW) {
                vad.acceptWaveform(gain?.apply(frame) ?: frame.copyOf())
                filled = 0
                drain()
            }
        }
        chunker.closeIfIdle(window.end, idle)?.let { pending += Chunk(it, null) }
        recognizeReady(done = false)
    }

    fun finish() {
        vad.flush()
        drain()
        chunker.flush()?.let { pending += Chunk(it, null) }
        recognizeReady(done = true)
    }

    override fun close() = vad.release()

    private fun drain() {
        while (!vad.empty()) {
            val s = vad.front()
            val start = base + s.start
            chunker.add(start until start + s.samples.size)?.let { pending += Chunk(it, start) }
            vad.pop()
        }
    }

    /**
     * Silero clips word edges, so each chunk is cut again from the source with padding. Where padding or an
     * overlap reaches a neighbour, words are kept only up to the middle of the gap, so none comes out twice.
     */
    private fun recognizeReady(done: Boolean) {
        while (pending.isNotEmpty()) {
            val chunk = pending.first()
            val a = chunk.range.first
            val b = chunk.range.last + 1
            var from = a - slicing.padBefore
            var to = b + slicing.padAfter
            var lo = Long.MIN_VALUE
            var hi = Long.MAX_VALUE
            prevEnd?.let { p ->
                val mid = (a + p) / 2
                if (slicing.overlap > 0 && a - p < NEAR) {
                    from = a - slicing.overlap
                    lo = mid
                }
                if (p + slicing.padAfter > a - slicing.padBefore) lo = maxOf(lo, mid)
            }
            chunk.next?.let { n ->
                val mid = (b + n) / 2
                if (slicing.overlap > 0 && n - b < NEAR) {
                    to = b + slicing.overlap
                    hi = mid
                }
                if (b + slicing.padAfter > n - slicing.padBefore) hi = minOf(hi, mid)
            }
            if (!done && window.end < to) return
            pending.removeFirst()
            prevEnd = b
            from = maxOf(from, 0)
            val samples = window.slice(from, to)
            if (samples.isEmpty()) continue
            val offsetMs = (partStart + from) * 1000 / TARGET_RATE
            val endMs = offsetMs + samples.size * 1000L / TARGET_RATE
            if (endMs <= skipUntilMs) continue
            val loMs = if (lo == Long.MIN_VALUE) Long.MIN_VALUE else (partStart + lo) * 1000 / TARGET_RATE
            val hiMs = if (hi == Long.MAX_VALUE) Long.MAX_VALUE else (partStart + hi) * 1000 / TARGET_RATE
            run {
                var words = read(recognizer, samples, offsetMs)
                plain?.let { words = WordMerge.merge(words, read(it, samples, offsetMs, hotwords)) }
                words = words.filter { it.startMs in loMs until hiMs }
                if (loMs != Long.MIN_VALUE) words = dropRepeats(words)
                Words.lines(words, minOf(endMs, hiMs)).forEach(emit)
                words.takeLast(REPEAT_WORDS).forEach {
                    recent += it
                    if (recent.size > REPEAT_WORDS) recent.removeFirst()
                }
            }
        }
    }

    private fun read(model: OfflineRecognizer, samples: FloatArray, offsetMs: Long, hotwords: String = ""): List<Word> {
        val stream = if (hotwords.isEmpty()) model.createStream() else model.createStream(hotwords)
        try {
            stream.acceptWaveform(samples, TARGET_RATE)
            model.decode(stream)
            val result = model.getResult(stream)
            return Words.assemble(result.tokens, result.timestamps, offsetMs)
        } finally {
            stream.release()
        }
    }

    /**
     * The middle of a cut is a rough border: one word decoded in both chunks can land on either side of it
     * with slightly different times. Leading words that repeat the last ones given out shortly before are dropped.
     */
    private fun dropRepeats(words: List<Word>): List<Word> {
        val last = recent.lastOrNull() ?: return words
        var skip = 0
        while (skip < minOf(words.size, REPEAT_WORDS)) {
            val w = words[skip]
            if (w.startMs > last.startMs + REPEAT_MS) break
            if (recent.none { same(it.text, w.text) }) break
            skip++
        }
        return if (skip == 0) words else words.drop(skip)
    }

    private fun same(a: String, b: String) = a.lowercase().trim { !it.isLetterOrDigit() } == b.lowercase().trim { !it.isLetterOrDigit() }

    companion object {
        const val VAD_WINDOW = 512
        private const val REPEAT_WORDS = 3
        private const val REPEAT_MS = 1_500L
        // Longest chunk plus padding, overlap and the wait for the next VAD segment that closes it.
        const val WINDOW_SAMPLES = TARGET_RATE * 60
        // Chunks closer than this were cut by the length limit, not by a pause.
        private const val NEAR = TARGET_RATE / 2
    }
}

/**
 * Brings quiet speech up for VAD: follows the loudness of 32 ms frames and lifts it towards -20 dBFS,
 * at most by 20 dB, falling back slowly so a pause does not pump the noise up at once.
 */
class VadGain {
    private var envelope = FLOOR
    private var lastGain = 1f

    fun apply(frame: FloatArray): FloatArray {
        var sum = 0.0
        for (s in frame) sum += s * s
        val rms = Math.sqrt(sum / frame.size).toFloat() + 1e-9f
        envelope = maxOf(rms, envelope * DECAY)
        val gain = (TARGET / envelope).coerceIn(1f, MAX_GAIN)
        val out = FloatArray(frame.size)
        val step = (gain - lastGain) / (frame.size - 1)
        for (i in frame.indices) out[i] = (frame[i] * (lastGain + step * i)).coerceIn(-1f, 1f)
        lastGain = gain
        return out
    }

    private companion object {
        const val TARGET = 0.1f
        const val MAX_GAIN = 10f
        const val FLOOR = 0.001f
        // 20 dB down over 3 s of 512-sample frames at 16 kHz.
        val DECAY = Math.pow(10.0, -1.0 / (3.0 * 16_000 / 512)).toFloat()
    }
}
