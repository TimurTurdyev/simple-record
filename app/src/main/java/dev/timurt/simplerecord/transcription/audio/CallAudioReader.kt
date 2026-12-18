package dev.timurt.simplerecord.transcription.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.timurt.simplerecord.core.logging.Logger
import java.nio.ByteOrder

/** Decodes a recording to mono float chunks at [outRate], 16 kHz for recognition by default. */
class CallAudioReader(private val context: Context, private val outRate: Int = TARGET_RATE) {

    class UnsupportedAudio(message: String) : Exception(message)

    /** Length from the container, without decoding. */
    fun durationUs(uri: Uri): Long? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).map(extractor::getTrackFormat)
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }
                ?.getLong(MediaFormat.KEY_DURATION)
        } catch (e: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    /** Which sound to take from a stereo recording; mono files give their only channel for any of them. */
    enum class Channel { Mix, Left, Right }

    /**
     * Calls [onChunk] with consecutive chunks; [onChunk] returns false to stop early.
     * Starts near [fromUs]; [onStart] gets the position decoding really starts at.
     */
    fun read(uri: Uri, fromUs: Long = 0, channel: Channel = Channel.Mix, onStart: (Long) -> Unit = {}, onChunk: (FloatArray) -> Boolean) {
        var convert: ((FloatArray) -> FloatArray)? = null
        decode(uri, fromUs, onStart) { pcm, frames, channels, rate ->
            val mono = when {
                channels == 1 -> pcm.copyOf(frames)
                channel == Channel.Left -> Downmix.channel(pcm, frames, channels, 0)
                channel == Channel.Right -> Downmix.channel(pcm, frames, channels, 1)
                else -> Downmix.toMono(pcm, frames, channels)
            }
            val c = convert ?: converter(rate).also { convert = it }
            val chunk = c(mono)
            chunk.isEmpty() || onChunk(chunk)
        }
    }

    /** Our own recordings are 48 kHz and divide evenly; files from other recorders may be 44.1, 8 or 22.05 kHz. */
    private fun converter(rate: Int): (FloatArray) -> FloatArray {
        if (rate % outRate == 0) return Decimator(rate / outRate)::process
        log.d { "resample $rate -> $outRate" }
        return Resampler(rate, outRate)::process
    }

    /** Whether a stereo recording has each side of the call in its own channel; looks at the first [probeUs]. */
    fun isSplit(uri: Uri, probeUs: Long = PROBE_US): Boolean {
        val separation = Downmix.Separation()
        var stereo = false
        decode(uri, 0, {}) { pcm, frames, channels, rate ->
            stereo = channels == 2
            if (stereo) separation.add(pcm, frames)
            stereo && separation.frames < probeUs * rate / 1_000_000
        }
        return stereo && separation.split
    }

    /** Decoded interleaved samples, each buffer once; [onPcm] must not keep the array and returns false to stop. */
    private fun decode(uri: Uri, fromUs: Long, onStart: (Long) -> Unit, onPcm: (FloatArray, Int, Int, Int) -> Boolean) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw UnsupportedAudio("no audio track")
            extractor.selectTrack(track)
            if (fromUs > 0) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            log.d { "decoding $mime ${format.getInteger(MediaFormat.KEY_SAMPLE_RATE)} Hz" }
            pump(extractor, decoder, onStart, onPcm)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun pump(extractor: MediaExtractor, codec: MediaCodec, onStart: (Long) -> Unit, onPcm: (FloatArray, Int, Int, Int) -> Boolean) {
        // The decoder drops its pre-roll after a seek, so the first output, not the seek target, is where audio starts.
        var started = false
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var channels = 1
        var rate = DEFAULT_RATE
        var floatPcm = false
        while (true) {
            // Feed every free input buffer without waiting; waiting per 20 ms frame added minutes on long calls.
            var fed = false
            while (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(0)
                if (inIndex < 0) break
                val buffer = codec.getInputBuffer(inIndex)!!
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
                fed = true
            }
            val outIndex = codec.dequeueOutputBuffer(info, if (fed) 0 else TIMEOUT_US)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val out = codec.outputFormat
                    channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    log.d { "decoder output $rate Hz x$channels float=$floatPcm" }
                }
                outIndex >= 0 -> {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0) {
                        if (!started) {
                            started = true
                            onStart(info.presentationTimeUs.coerceAtLeast(0))
                        }
                        val buffer = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                        buffer.position(info.offset).limit(info.offset + info.size)
                        val n = toFloat(buffer, floatPcm)
                        codec.releaseOutputBuffer(outIndex, false)
                        if (!onPcm(pcmFloat, n / channels, channels, rate)) return
                    } else {
                        codec.releaseOutputBuffer(outIndex, false)
                    }
                    if (eos) return
                }
            }
        }
    }

    private var pcm = ShortArray(0)
    private var pcmFloat = FloatArray(0)

    /** Converts the buffer into [pcmFloat]; returns the number of samples over all channels. */
    private fun toFloat(buffer: java.nio.ByteBuffer, floatPcm: Boolean): Int {
        val n: Int
        if (floatPcm) {
            val f = buffer.asFloatBuffer()
            n = f.remaining()
            if (pcmFloat.size < n) pcmFloat = FloatArray(n)
            f.get(pcmFloat, 0, n)
        } else {
            val s = buffer.asShortBuffer()
            n = s.remaining()
            if (pcm.size < n) pcm = ShortArray(n)
            if (pcmFloat.size < n) pcmFloat = FloatArray(n)
            s.get(pcm, 0, n)
            for (i in 0 until n) pcmFloat[i] = pcm[i] / 32768f
        }
        return n
    }

    companion object {
        const val TARGET_RATE = 16_000
        private const val DEFAULT_RATE = 48_000
        private const val TIMEOUT_US = 10_000L
        // A minute of a call nearly always has each side speaking alone at some point.
        private const val PROBE_US = 60_000_000L
        private val log = Logger("CallAudio")
    }
}
