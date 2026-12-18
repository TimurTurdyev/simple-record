package dev.timurt.simplerecord.recording.capture

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.DataInputStream
import java.io.File
import kotlin.math.abs

/**
 * The dictaphone's source: the microphone encoded by Android's own encoder. While [paused] the mic
 * keeps running for the level meter, but nothing is encoded, so the timeline has no gap.
 */
class MicCapture(
    private val dispatchers: AppDispatchers,
    /** Debug builds only: a 48 kHz mono 16-bit WAV played instead of the microphone, for the emulator and screenshots. */
    private val fakeMic: () -> File? = { null },
) : AudioCapture {
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _level = MutableStateFlow(0f)
    /** Peak of the last block, 0..1, for the waveform. */
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _recordedMs = MutableStateFlow(0L)
    /** Audio written since the start, pauses excluded. */
    val recordedMs: StateFlow<Long> = _recordedMs.asStateFlow()

    /** Gets each block that goes into the file, on the capture thread; must not block. */
    @Volatile var onPcm: ((ShortArray, Int) -> Unit)? = null

    fun setPaused(on: Boolean) {
        _paused.value = on
        log.i { if (on) "paused" else "resumed" }
    }

    fun reset() {
        _paused.value = false
        _recordedMs.value = 0
        _level.value = 0f
    }

    override fun open(config: CaptureConfig): Flow<AudioPacket> = flow {
        val source = fakeMic()?.let { FileSource(it) } ?: RecordSource()
        try {
            OpusPcmEncoder(RATE, 1, config.bitRate).use { encoder ->
                source.start()
                log.i { "mic capture started, ${config.bitRate} bit/s${if (source is FileSource) ", from a file" else ""}" }
                val block = ShortArray(FRAME)
                val packets = ArrayList<AudioPacket>(4)
                val base = _recordedMs.value * RATE / 1000
                var samples = 0L
                while (currentCoroutineContext().isActive) {
                    val n = source.read(block)
                    if (n < 0) throw CaptureEndedException("mic-read", "AudioRecord.read $n")
                    var peak = 0
                    for (i in 0 until n) peak = maxOf(peak, abs(block[i].toInt()))
                    _level.value = peak / 32768f
                    if (_paused.value) continue
                    onPcm?.invoke(block, n)
                    encoder.encode(block, n, (base + samples) * 1_000_000 / RATE, packets::add)
                    packets.forEach { emit(it) }
                    packets.clear()
                    samples += n
                    _recordedMs.value = (base + samples) * 1000 / RATE
                }
            }
        } finally {
            source.close()
            _level.value = 0f
        }
    }.flowOn(dispatchers.io)

    private interface Source : AutoCloseable {
        fun start()
        fun read(block: ShortArray): Int
    }

    // RECORD_AUDIO is checked by the caller before a recording starts.
    @SuppressLint("MissingPermission")
    private class RecordSource : Source {
        private val record = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 2),
        ).also {
            if (it.state != AudioRecord.STATE_INITIALIZED) {
                it.release()
                throw CaptureEndedException("mic-unavailable", "AudioRecord not initialized")
            }
        }

        override fun start() = record.startRecording()
        override fun read(block: ShortArray): Int = record.read(block, 0, block.size)
        override fun close() {
            runCatching { record.stop() }
            record.release()
        }
    }

    /** Plays the file at real-time pace, then silence. */
    private class FileSource(file: File) : Source {
        private val input = DataInputStream(file.inputStream().buffered())
        private val bytes = ByteArray(FRAME * 2)
        private var startedNs = 0L
        private var served = 0L
        private var ended = false

        init {
            input.skipBytes(WAV_HEADER)
        }

        override fun start() {
            startedNs = System.nanoTime()
        }

        override fun read(block: ShortArray): Int {
            val due = startedNs + served * 1_000_000_000L / RATE
            val wait = due - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            block.fill(0)
            if (!ended) {
                var n = 0
                while (n < bytes.size) {
                    val got = input.read(bytes, n, bytes.size - n)
                    if (got < 0) {
                        ended = true
                        break
                    }
                    n += got
                }
                for (i in 0 until n / 2) block[i] = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xff)).toShort()
            }
            served += block.size
            return block.size
        }

        override fun close() = input.close()
    }

    private companion object {
        val log = Logger("MicCapture")
        const val RATE = 48_000
        const val FRAME = 960
        const val WAV_HEADER = 44
    }
}
