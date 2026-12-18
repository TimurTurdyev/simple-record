package dev.timurt.simplerecord.recording.monitor

import android.media.MediaCodec
import android.media.MediaFormat
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.capture.AudioPacket
import dev.timurt.simplerecord.recording.capture.OpusHead
import dev.timurt.simplerecord.recording.policy.CapturePlan
import dev.timurt.simplerecord.recording.session.PacketObserver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.max

/**
 * Decodes the captured audio alongside the recording to notice a capture that delivers only zeros,
 * or a stereo one where a side went missing. Best effort: when the decoder is busy a packet is skipped,
 * the recording itself never waits for it.
 */
class SilenceMonitor(
    /** The user muted the call; null when the detection mode cannot tell. */
    private val muted: StateFlow<Boolean?> = MutableStateFlow(null),
    private val verdicts: CaptureVerdicts? = null,
) : PacketObserver {
    private val detector = SilenceDetector()
    private val _silent = MutableStateFlow(false)
    val silent: StateFlow<Boolean> = _silent.asStateFlow()

    private val sides = SideCheck()
    private val _oneSide = MutableStateFlow(false)
    /** One side is at digital zero while the other sounds, and the microphone is not muted as far as we know. */
    val oneSide: StateFlow<Boolean> = _oneSide.asStateFlow()

    private var codec: MediaCodec? = null
    private var channels = 2
    private val info = MediaCodec.BufferInfo()
    @Volatile private var call: CallInfo? = null
    @Volatile private var plan: CapturePlan? = null

    override fun onStart(call: CallInfo, plan: CapturePlan) {
        this.call = call
        this.plan = plan
    }

    override fun onPacket(packet: AudioPacket) {
        if (packet.isConfig) {
            configure(packet.data)
            return
        }
        val c = codec ?: return
        try {
            decode(c, packet)
        } catch (e: Exception) {
            // One failure is enough: a broken codec would log a stack trace every 20 ms for the whole call.
            log.w(e) { "silence monitor off for this part" }
            runCatching { c.release() }
            codec = null
        }
    }

    private fun decode(c: MediaCodec, packet: AudioPacket) {
        val inIndex = c.dequeueInputBuffer(0)
        if (inIndex >= 0) {
            val buffer = c.getInputBuffer(inIndex)!!
            if (buffer.capacity() >= packet.data.size) {
                buffer.clear()
                buffer.put(packet.data)
                c.queueInputBuffer(inIndex, 0, packet.data.size, packet.ptsUs, 0)
            } else {
                c.queueInputBuffer(inIndex, 0, 0, packet.ptsUs, 0)
            }
        }
        drain(c)
    }

    override fun onStop() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        val c = call
        val p = plan
        if (sides.blocks > 0 && c != null && p != null) verdicts?.record(c.route, p, sides.verdict())
        call = null
        plan = null
        detector.reset()
        sides.reset()
        _silent.value = false
        _oneSide.value = false
    }

    private fun drain(c: MediaCodec) {
        while (true) {
            val outIndex = c.dequeueOutputBuffer(info, 0)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                channels = c.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                continue
            }
            if (outIndex < 0) return
            if (info.size > 0) {
                val samples = c.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                val frames = info.size / 2 / channels
                val durationMs = frames * 1000L / SAMPLE_RATE
                val peak = if (channels == 2) feedSides(samples, frames, durationMs) else peakOf(samples, info.size / 2)
                if (detector.feed(peak / 32768f, durationMs)) {
                    _silent.value = detector.silent
                    log.w { if (detector.silent) "capture delivers silence" else "sound is back" }
                }
            }
            c.releaseOutputBuffer(outIndex, false)
        }
    }

    private fun peakOf(samples: ShortBuffer, count: Int): Int {
        var peak = 0
        for (i in 0 until count) peak = max(peak, abs(samples.get(i).toInt()))
        return peak
    }

    /** Feeds the side check with one stereo block and returns the block's overall peak. */
    private fun feedSides(samples: ShortBuffer, frames: Int, durationMs: Long): Int {
        var left = 0
        var right = 0
        var diff = 0
        for (i in 0 until frames) {
            val l = samples.get(2 * i).toInt()
            val r = samples.get(2 * i + 1).toInt()
            left = max(left, abs(l))
            right = max(right, abs(r))
            diff = max(diff, abs(l - r))
        }
        if (sides.feed(left / 32768f, right / 32768f, diff / 32768f, durationMs)) {
            log.w { if (sides.oneSideSilent) "one side of the call went silent" else "both sides are heard again" }
        }
        // A messenger's playback is exact zeros whenever the other side is quiet: only a silent microphone is a fault.
        val lost = sides.oneSideSilent && !(plan == CapturePlan.DirectMessenger && sides.rightSilent)
        val warn = lost && muted.value != true
        if (warn != _oneSide.value) _oneSide.value = warn
        return max(left, right)
    }

    /** A new part starts with a new codec config (OpusHead). */
    private fun configure(opusHead: ByteArray) {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching {
            channels = OpusHead.channels(opusHead) ?: 2
            // OpusHead: pre-skip as little-endian samples at 48 kHz in bytes 10-11.
            val preSkip = (opusHead[10].toInt() and 0xFF) or ((opusHead[11].toInt() and 0xFF) shl 8)
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, channels).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(opusHead))
                setByteBuffer("csd-1", nanos(preSkip * 1_000_000_000L / SAMPLE_RATE))
                setByteBuffer("csd-2", nanos(SEEK_PREROLL_NS))
            }
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
                configure(format, null, null, 0)
                start()
            }
        }.onSuccess { codec = it }.onFailure { log.w(it) { "silence monitor off for this part" } }
    }

    private fun nanos(value: Long): ByteBuffer =
        ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).apply { flip() }

    private companion object {
        val log = Logger("SilenceMonitor")
        const val SAMPLE_RATE = 48_000
        const val SEEK_PREROLL_NS = 80_000_000L
    }
}
