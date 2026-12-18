package dev.timurt.simplerecord.recording.capture

class AudioPacket(
    val data: ByteArray,
    /** Encoder timestamp in microseconds; 0 for config packets. */
    val ptsUs: Long,
    val isConfig: Boolean,
    val isKeyFrame: Boolean,
)
