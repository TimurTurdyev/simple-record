package dev.timurt.simplerecord.recording.capture.direct

import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.ShellConnection
import dev.timurt.simplerecord.recording.capture.AudioCapture
import dev.timurt.simplerecord.recording.capture.AudioPacket
import dev.timurt.simplerecord.recording.capture.CaptureConfig
import dev.timurt.simplerecord.recording.capture.OpusPcmEncoder
import dev.timurt.simplerecord.recording.capture.ShellStream
import dev.timurt.simplerecord.recording.policy.CapturePlan
import dev.timurt.simplerecord.shell.ShellContract
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import java.io.InputStream

/** The own capture: the shell process records PCM with AudioRecord, this side encodes it like the dictaphone. */
class DirectAudioCapture(shellConnection: ShellConnection, dispatchers: AppDispatchers) : AudioCapture {
    private val stream = ShellStream(shellConnection, dispatchers, log)

    override fun open(config: CaptureConfig): Flow<AudioPacket> {
        val code = codeOf(config.plan)
        return stream.open(
            what = "own capture plan=${config.plan} bitRate=${config.bitRate}",
            start = { shell, scid -> shell.startDirectCapture(scid, code) },
            read = { input, scid -> readPcm(input, scid, code, config.bitRate) },
        )
    }

    private suspend fun ProducerScope<AudioPacket>.readPcm(input: InputStream, scid: String, code: Int, bitRate: Int): Long {
        val parser = PcmStreamParser(input)
        val header = parser.readHeader()
        if (header.plan != code) throw PcmProtocolException("stream of plan ${header.plan}, asked for $code")
        var packets = 0L
        var flags = 0
        OpusPcmEncoder(header.sampleRate, header.channels, bitRate).use { encoder ->
            val ready = ArrayList<AudioPacket>(4)
            while (true) {
                ensureActive()
                val frame = parser.readFrame() ?: return packets
                val silenced = frame.flags and SILENCED
                if (silenced != flags and SILENCED) logSilenced(scid, silenced)
                flags = frame.flags
                encoder.encode(frame.pcm, frame.frames, frame.ptsUs, ready::add)
                for (packet in ready) {
                    if (packet.isConfig) log.d { "config packet ${packet.data.size} bytes, ${header.channels} channels" }
                    else if (packets++ == 0L) log.d { "first media packet pts=${packet.ptsUs}us" }
                    send(packet)
                }
                ready.clear()
            }
        }
    }

    private fun logSilenced(scid: String, silenced: Int) {
        log.w {
            "Android silences the capture: left=${silenced and ShellContract.PCM_FLAG_LEFT_SILENCED != 0} " +
                "right=${silenced and ShellContract.PCM_FLAG_RIGHT_SILENCED != 0} scid=$scid"
        }
    }

    private fun codeOf(plan: CapturePlan): Int = when (plan) {
        CapturePlan.DirectVoiceCall -> ShellContract.DIRECT_PLAN_VOICE_CALL
        CapturePlan.DirectSplit -> ShellContract.DIRECT_PLAN_SPLIT
        CapturePlan.DirectMessenger -> ShellContract.DIRECT_PLAN_MESSENGER
        CapturePlan.ScrcpyVoiceCall -> throw IllegalArgumentException("scrcpy plan is not an own capture")
    }

    private companion object {
        val log = Logger("DirectCapture")
        const val SILENCED = ShellContract.PCM_FLAG_LEFT_SILENCED or ShellContract.PCM_FLAG_RIGHT_SILENCED
    }
}
