package dev.timurt.simplerecord.recording.capture

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

class ScrcpyProtocolException(message: String) : IOException(message)

/** Reads the scrcpy-server audio stream sent with send_stream_meta and send_frame_meta. */
class ScrcpyStreamParser(input: InputStream) {
    private val stream = DataInputStream(input)
    private var seenConfig = false

    /** Reads the leading codec id and fails if the device disabled the stream. */
    fun readCodecId(): Int {
        val id = try {
            stream.readInt()
        } catch (e: EOFException) {
            throw ScrcpyProtocolException("stream closed before codec id")
        }
        when (id) {
            CODEC_DISABLED -> throw ScrcpyProtocolException("device could not capture audio")
            CODEC_CONFIG_ERROR -> throw ScrcpyProtocolException("server configuration error")
        }
        return id
    }

    /** Returns the next audio packet, or null when the stream ends cleanly between packets. */
    fun readPacket(): AudioPacket? {
        while (true) {
            val first = stream.read()
            if (first < 0) return null
            val header = ByteArray(HEADER_SIZE)
            header[0] = first.toByte()
            readFully(header, 1, HEADER_SIZE - 1, "header")
            val ptsAndFlags = header.longAt(0)
            val size = header.intAt(8)

            if (ptsAndFlags and FLAG_SESSION != 0L) continue

            if (size !in 1..MAX_PACKET_SIZE) throw ScrcpyProtocolException("bad packet size $size")
            val isConfig = ptsAndFlags and FLAG_CONFIG != 0L
            if (!seenConfig && !isConfig) throw ScrcpyProtocolException("first packet is not a config packet")
            seenConfig = seenConfig || isConfig

            val data = ByteArray(size)
            readFully(data, 0, size, "payload")
            return AudioPacket(
                data = data,
                ptsUs = if (isConfig) 0L else ptsAndFlags and PTS_MASK,
                isConfig = isConfig,
                isKeyFrame = ptsAndFlags and FLAG_KEY_FRAME != 0L,
            )
        }
    }

    private fun readFully(buffer: ByteArray, offset: Int, length: Int, what: String) {
        try {
            stream.readFully(buffer, offset, length)
        } catch (e: EOFException) {
            throw ScrcpyProtocolException("stream truncated in packet $what")
        }
    }

    private fun ByteArray.longAt(i: Int): Long {
        var v = 0L
        for (k in 0 until 8) v = (v shl 8) or (this[i + k].toLong() and 0xFF)
        return v
    }

    private fun ByteArray.intAt(i: Int): Int {
        var v = 0
        for (k in 0 until 4) v = (v shl 8) or (this[i + k].toInt() and 0xFF)
        return v
    }

    companion object {
        const val CODEC_ID_OPUS = 0x6f707573
        const val CODEC_DISABLED = 0
        const val CODEC_CONFIG_ERROR = 1
        const val HEADER_SIZE = 12
        const val MAX_PACKET_SIZE = 1 shl 20
        const val FLAG_SESSION = 1L shl 63
        const val FLAG_CONFIG = 1L shl 62
        const val FLAG_KEY_FRAME = 1L shl 61
        const val PTS_MASK = FLAG_KEY_FRAME - 1
    }
}
