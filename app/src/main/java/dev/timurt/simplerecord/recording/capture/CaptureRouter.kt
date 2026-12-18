package dev.timurt.simplerecord.recording.capture

import dev.timurt.simplerecord.recording.policy.CapturePlan
import kotlinx.coroutines.flow.Flow

/** Hands each part to the engine of its plan; the session sees one [AudioCapture]. */
class CaptureRouter(private val scrcpy: AudioCapture, private val direct: AudioCapture) : AudioCapture {
    override fun open(config: CaptureConfig): Flow<AudioPacket> = when (config.plan) {
        CapturePlan.ScrcpyVoiceCall -> scrcpy
        CapturePlan.DirectVoiceCall, CapturePlan.DirectSplit, CapturePlan.DirectMessenger -> direct
    }.open(config)
}
