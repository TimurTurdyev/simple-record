package dev.timurt.simplerecord.recording.output

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.ParcelFileDescriptor
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.recording.capture.AudioPacket
import dev.timurt.simplerecord.recording.capture.OpusHead
import java.nio.ByteBuffer

class OggAudioWriter(
    override val file: RecordingFile,
    private val fd: ParcelFileDescriptor,
) : RecordingWriter {
    private val muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
    private val info = MediaCodec.BufferInfo()
    private val pts = PtsMapper(onJump = { delta -> log.w { "timestamp jump ${delta}us collapsed in ${file.name}" } })
    private var track = -1
    private var failed = false
    private var finished = false

    override var mediaPackets = 0L
        private set

    override fun write(packet: AudioPacket) {
        if (failed) throw RecordingWriteException("writer already failed")
        try {
            if (packet.isConfig) {
                startTrack(packet)
                return
            }
            if (track < 0) throw RecordingWriteException("media packet before codec config")
            info.set(0, packet.data.size, pts.map(packet.ptsUs), if (packet.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            muxer.writeSampleData(track, ByteBuffer.wrap(packet.data), info)
            mediaPackets++
        } catch (e: RecordingWriteException) {
            failed = true
            throw e
        } catch (e: Exception) {
            failed = true
            log.e(e) { "write failed in ${file.name} after $mediaPackets packets" }
            throw RecordingWriteException("cannot write ${file.name}", e)
        }
    }

    private fun startTrack(config: AudioPacket) {
        if (track >= 0) {
            log.d { "repeated codec config ignored" }
            return
        }
        val channels = OpusHead.channels(config.data) ?: DEFAULT_CHANNELS.also {
            log.w { "no channel count in codec config of ${config.data.size} bytes, using $it" }
        }
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, channels).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(config.data))
        }
        track = muxer.addTrack(format)
        muxer.start()
        log.d { "track started in ${file.name}: channels=$channels, config ${config.data.size} bytes" }
    }

    override fun finish(): FinishResult {
        val result = FinishResult(mediaPackets, pts.lastPtsUs.coerceAtLeast(0))
        if (finished) return result
        finished = true
        if (track >= 0) {
            runCatching { muxer.stop() }.onFailure { log.e(it) { "muxer stop failed for ${file.name}" } }
        }
        runCatching { muxer.release() }
        runCatching { fd.close() }
        log.i { "finished ${file.name}: packets=$mediaPackets duration=${result.durationUs / 1000}ms" }
        return result
    }

    private companion object {
        val log = Logger("OggWriter")
        // Granules in OGG (RFC 7845) are always counted at 48 kHz, whatever the input rate was.
        const val SAMPLE_RATE = 48_000
        const val DEFAULT_CHANNELS = 2
    }
}
