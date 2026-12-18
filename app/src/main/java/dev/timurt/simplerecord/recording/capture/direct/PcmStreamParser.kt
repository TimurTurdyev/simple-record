package dev.timurt.simplerecord.recording.capture.direct

import dev.timurt.simplerecord.shell.ShellContract
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PcmProtocolException(message: String) : IOException(message)

/** Reads the own capture stream written by the shell's PcmFrameWriter. Not thread-safe. */
class PcmStreamParser(input: InputStream) {
    class Header(val sampleRate: Int, val channels: Int, val plan: Int)

    /** [pcm] is reused: valid until the next [readFrame]. */
    class Frame(val ptsUs: Long, val flags: Int, val pcm: ShortArray, val frames: Int)

    private val stream = DataInputStream(input)
    private var header: Header? = null
    private var bytes = ByteArray(0)
    private var pcm = ShortArray(0)

    fun readHeader(): Header {
        val raw = ByteArray(ShellContract.PCM_HEADER_BYTES)
        readFully(raw, raw.size, "header")
        val buffer = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        val magic = buffer.int
        if (magic != ShellContract.PCM_MAGIC) throw PcmProtocolException("bad magic 0x${magic.toString(16)}")
        val version = buffer.get().toInt()
        if (version != ShellContract.PCM_VERSION) throw PcmProtocolException("unsupported version $version")
        val channels = buffer.get().toInt()
        val plan = buffer.get().toInt()
        buffer.get()
        val rate = buffer.int
        if (channels !in 1..2) throw PcmProtocolException("bad channel count $channels")
        if (rate !in 8_000..96_000) throw PcmProtocolException("bad sample rate $rate")
        return Header(rate, channels, plan).also { header = it }
    }

    /** The next frame, or null when the stream ends cleanly between frames. */
    fun readFrame(): Frame? {
        val channels = header?.channels ?: throw PcmProtocolException("frame before header")
        val first = stream.read()
        if (first < 0) return null
        val head = ByteArray(ShellContract.PCM_FRAME_HEADER_BYTES)
        head[0] = first.toByte()
        readFully(head, head.size, "frame header", from = 1)
        val buffer = ByteBuffer.wrap(head).order(ByteOrder.BIG_ENDIAN)
        val pts = buffer.long
        val flags = buffer.int
        val length = buffer.int
        if (length < 0 || length > ShellContract.PCM_MAX_FRAME_BYTES || length % (2 * channels) != 0) {
            throw PcmProtocolException("bad frame length $length")
        }
        if (bytes.size < length) bytes = ByteArray(length)
        readFully(bytes, length, "frame")
        val samples = length / 2
        if (pcm.size < samples) pcm = ShortArray(samples)
        ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm, 0, samples)
        return Frame(pts, flags, pcm, samples / channels)
    }

    private fun readFully(target: ByteArray, length: Int, what: String, from: Int = 0) {
        try {
            stream.readFully(target, from, length - from)
        } catch (e: EOFException) {
            throw PcmProtocolException("stream truncated in $what")
        }
    }
}
