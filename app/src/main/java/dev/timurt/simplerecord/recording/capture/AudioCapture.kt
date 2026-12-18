package dev.timurt.simplerecord.recording.capture

import dev.timurt.simplerecord.recording.policy.CapturePlan
import kotlinx.coroutines.flow.Flow

/** 32 kbit/s: at 16 the transcripts lost about two points of words, above 32 nothing changes. */
data class CaptureConfig(val bitRate: Int = 32_000, val plan: CapturePlan = CapturePlan.ScrcpyVoiceCall)

/** Why a capture stopped on its own: the session treats this as an interruption, not as success. */
class CaptureEndedException(val reason: String, val detail: String) : Exception("capture ended: $reason ($detail)")

interface AudioCapture {
    /**
     * Cold stream of encoded packets; the first one is the codec config.
     * Completing without cancellation never happens: a capture that stops by itself
     * fails with [CaptureEndedException] or another error.
     */
    fun open(config: CaptureConfig): Flow<AudioPacket>
}
