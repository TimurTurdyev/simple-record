package dev.timurt.simplerecord.recording.capture

import android.media.MediaCodec
import android.media.MediaFormat
import dev.timurt.simplerecord.core.logging.Logger
import java.nio.ByteOrder

/**
 * PCM16 -> packets of Android's MIMETYPE_AUDIO_OPUS encoder. The first packet is the config as a bare OpusHead,
 * media packets carry the timestamps of the input. Not thread-safe: one owner feeds and closes it.
 */
class OpusPcmEncoder(private val sampleRate: Int, private val channels: Int, bitRate: Int) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()

    init {
        try {
            codec.configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, channels).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            codec.start()
        } catch (e: Exception) {
            log.w(e) { "codec failed to start: rate=$sampleRate channels=$channels" }
            codec.release()
            throw e
        }
        log.i { "started: rate=$sampleRate channels=$channels bitRate=$bitRate" }
    }

    /**
     * Encodes [frames] interleaved frames of [pcm]; waits for the codec instead of dropping audio.
     * [emit] gets the packets ready so far, on this thread.
     */
    fun encode(pcm: ShortArray, frames: Int, ptsUs: Long, emit: (AudioPacket) -> Unit) {
        val total = frames * channels
        var offset = 0
        var waits = 0
        while (offset < total) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index < 0) {
                check(++waits < MAX_WAITS) { "encoder took no input for ${MAX_WAITS * TIMEOUT_US / 1000} ms" }
                drain(emit)
                continue
            }
            waits = 0
            val input = codec.getInputBuffer(index)!!.apply { clear() }.order(ByteOrder.nativeOrder())
            val count = minOf(total - offset, input.capacity() / 2 / channels * channels)
            input.asShortBuffer().put(pcm, offset, count)
            codec.queueInputBuffer(index, 0, count * 2, ptsUs + offset / channels * 1_000_000L / sampleRate, 0)
            offset += count
        }
        drain(emit)
    }

    /** Ends a stream that ran to its end: the codec gives out the last 20-40 ms it still holds. */
    fun finish(ptsUs: Long, emit: (AudioPacket) -> Unit) {
        var waits = 0
        var index = codec.dequeueInputBuffer(TIMEOUT_US)
        while (index < 0) {
            if (++waits >= MAX_WAITS) {
                log.w { "no input buffer for the end of stream" }
                return
            }
            drain(emit)
            index = codec.dequeueInputBuffer(TIMEOUT_US)
        }
        codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        repeat(MAX_WAITS) { if (drain(emit, TIMEOUT_US)) return }
        log.w { "encoder did not finish the stream" }
    }

    /** Returns true at the end of stream. */
    private fun drain(emit: (AudioPacket) -> Unit, timeoutUs: Long = 0): Boolean {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, timeoutUs)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) return false
            val out = codec.getOutputBuffer(index)!!
            val data = ByteArray(info.size).also { out.position(info.offset); out.get(it) }
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            val pts = info.presentationTimeUs
            codec.releaseOutputBuffer(index, false)
            if (data.isNotEmpty()) {
                if (config) emit(AudioPacket(configOf(data), 0, isConfig = true, isKeyFrame = false))
                else emit(AudioPacket(data, pts, isConfig = false, isKeyFrame = true))
            }
            if (end) return true
        }
    }

    private fun configOf(data: ByteArray): ByteArray = OpusHead.unwrap(data) ?: data.also {
        log.w { "unknown codec config of ${it.size} bytes passed as is" }
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
    }

    private companion object {
        val log = Logger("OpusEncoder")
        const val TIMEOUT_US = 10_000L
        const val MAX_WAITS = 300
    }
}
