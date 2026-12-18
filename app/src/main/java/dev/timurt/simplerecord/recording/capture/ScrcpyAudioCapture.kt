package dev.timurt.simplerecord.recording.capture

import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.ShellConnection
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import java.io.InputStream

class ScrcpyAudioCapture(
    shellConnection: ShellConnection,
    private val installer: ServerJarInstaller,
    dispatchers: AppDispatchers,
) : AudioCapture {
    private val stream = ShellStream(shellConnection, dispatchers, log)

    override fun open(config: CaptureConfig): Flow<AudioPacket> = flow {
        val jar = installer.install()
        val packets = stream.open(
            what = "scrcpy capture bitRate=${config.bitRate}",
            start = { shell, scid -> shell.startCapture(jar.path, scid, config.bitRate) },
            read = { input, _ -> readPackets(input) },
        )
        emitAll(packets)
    }

    private suspend fun ProducerScope<AudioPacket>.readPackets(input: InputStream): Long {
        val parser = ScrcpyStreamParser(input)
        val codec = parser.readCodecId()
        if (codec != ScrcpyStreamParser.CODEC_ID_OPUS) {
            throw ScrcpyProtocolException("unexpected codec id 0x${codec.toString(16)}")
        }
        var packets = 0L
        while (true) {
            ensureActive()
            val packet = parser.readPacket() ?: return packets
            if (packet.isConfig) log.d { "config packet ${packet.data.size} bytes" }
            else if (packets == 0L) log.d { "first media packet pts=${packet.ptsUs}us" }
            if (!packet.isConfig) packets++
            send(packet)
        }
    }

    private companion object {
        val log = Logger("ScrcpyCapture")
    }
}
