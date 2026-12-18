package dev.timurt.simplerecord.recording.capture

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The codec config: a bare OpusHead (RFC 7845), or Android encoder's AOPUSHDR sections around it. */
object OpusHead {
    private val MAGIC = "OpusHead".toByteArray()
    private val ANDROID_MARKER = "AOPUSHDR".toByteArray()
    private const val MIN_SIZE = 19

    /** Channel count from a bare OpusHead; null for anything else. */
    fun channels(head: ByteArray): Int? {
        if (!isBare(head)) return null
        return (head[9].toInt() and 0xFF).takeIf { it > 0 }
    }

    /** The bare OpusHead, the way scrcpy's Streamer.fixOpusConfigPacket cuts it out; null if not recognized. */
    fun unwrap(config: ByteArray): ByteArray? {
        if (isBare(config)) return config
        if (config.size < 16 || !config.startsWith(ANDROID_MARKER)) return null
        // The section length is in native byte order.
        val size = ByteBuffer.wrap(config, 8, 8).order(ByteOrder.nativeOrder()).long
        if (size < MIN_SIZE || size > config.size - 16) return null
        return config.copyOfRange(16, 16 + size.toInt()).takeIf { isBare(it) }
    }

    private fun isBare(data: ByteArray) = data.size >= MIN_SIZE && data.startsWith(MAGIC)

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (i in prefix.indices) if (this[i] != prefix[i]) return false
        return true
    }
}
