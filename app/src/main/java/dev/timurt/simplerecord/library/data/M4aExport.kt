package dev.timurt.simplerecord.library.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.audio.CallAudioReader
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * A call as one M4A (AAC) file for sharing: phones, players and messengers that do not open OGG.
 * Storage stays in the original format; this copy is made on request and lives in the cache.
 */
class M4aExport(private val context: Context, private val dispatchers: AppDispatchers) {

    suspend fun export(call: CallEntry): File = withContext(dispatchers.io) {
        val dir = File(context.cacheDir, SHARE_DIR).apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val out = File(dir, call.first.fileName.removeSuffix(".ogg") + ".m4a")
        val job = coroutineContext[Job]
        val started = System.currentTimeMillis()
        Encoder(out).use { encoder ->
            val reader = CallAudioReader(context, RATE)
            for (part in call.parts) {
                reader.read(part.uri) { chunk ->
                    encoder.write(chunk)
                    job?.isActive != false
                }
            }
            encoder.finish()
        }
        log.i { "m4a ready: ${call.parts.size} part(s), ${out.length() / 1024} KB in ${System.currentTimeMillis() - started} ms" }
        out
    }

    private class Encoder(out: File) : AutoCloseable {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        private val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        private var samples = 0L

        init {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        fun write(chunk: FloatArray) {
            val pcm = ShortArray(chunk.size) { (chunk[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
            var off = 0
            while (off < pcm.size) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index < 0) {
                    drain(endOfStream = false)
                    continue
                }
                val buffer = codec.getInputBuffer(index)!!.apply { clear() }
                val n = minOf(buffer.capacity() / 2, pcm.size - off)
                buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, off, n)
                codec.queueInputBuffer(index, 0, n * 2, samples * 1_000_000 / RATE, 0)
                samples += n
                off += n
                drain(endOfStream = false)
            }
        }

        fun finish() {
            while (true) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(endOfStream = false)
            }
            drain(endOfStream = true)
        }

        private fun drain(endOfStream: Boolean) {
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    index >= 0 -> {
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0 && track >= 0) muxer.writeSampleData(track, codec.getOutputBuffer(index)!!, info)
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    !endOfStream -> return
                }
            }
        }

        override fun close() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (track >= 0) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    companion object {
        /** Folder under the cache shared through the FileProvider. */
        const val SHARE_DIR = "share"
        private val log = Logger("M4aExport")
        private const val RATE = 48_000
        private const val BIT_RATE = 64_000
        private const val TIMEOUT_US = 10_000L
    }
}
