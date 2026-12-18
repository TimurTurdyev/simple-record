package dev.timurt.simplerecord.shell.audio

import dev.timurt.simplerecord.shell.ShellContract
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes the own capture stream. Header: magic, version, channels, plan (u8 each after the magic), reserved u8, sample rate.
 * Frame: pts in microseconds (i64), PCM_FLAG_* (i32), PCM length in bytes (i32), then the PCM. Fields are big-endian, PCM little-endian.
 * Not thread-safe: one capture thread writes.
 */
internal class PcmFrameWriter(private val output: OutputStream, private val maxSamples: Int) {
    private val buffer = ByteBuffer.allocate(ShellContract.PCM_FRAME_HEADER_BYTES + maxSamples * 2)

    fun writeHeader(sampleRate: Int, channels: Int, plan: Int) {
        buffer.clear()
        buffer.order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(ShellContract.PCM_MAGIC)
        buffer.put(ShellContract.PCM_VERSION.toByte())
        buffer.put(channels.toByte())
        buffer.put(plan.toByte())
        buffer.put(0)
        buffer.putInt(sampleRate)
        output.write(buffer.array(), 0, buffer.position())
        output.flush()
    }

    fun writeFrame(ptsUs: Long, flags: Int, pcm: ShortArray, samples: Int) {
        require(samples in 0..maxSamples) { "frame of $samples samples, at most $maxSamples" }
        buffer.clear()
        buffer.order(ByteOrder.BIG_ENDIAN)
        buffer.putLong(ptsUs)
        buffer.putInt(flags)
        buffer.putInt(samples * 2)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        buffer.asShortBuffer().put(pcm, 0, samples)
        output.write(buffer.array(), 0, ShellContract.PCM_FRAME_HEADER_BYTES + samples * 2)
    }
}
