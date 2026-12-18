package dev.timurt.simplerecord.recording.capture.direct

import dev.timurt.simplerecord.shell.ShellContract
import dev.timurt.simplerecord.shell.audio.PcmFrameWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class PcmStreamParserTest {
    private fun stream(write: PcmFrameWriter.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { PcmFrameWriter(it, maxSamples = 16).write() }.toByteArray()

    @Test
    fun `frames come back as written`() {
        val bytes = stream {
            writeHeader(48_000, 2, ShellContract.DIRECT_PLAN_SPLIT)
            writeFrame(1_000_000L, 0, shortArrayOf(1, -1, 32767, -32768), 4)
            writeFrame(1_020_000L, ShellContract.PCM_FLAG_GAP or ShellContract.PCM_FLAG_RIGHT_SILENCED, shortArrayOf(7, 0), 2)
        }
        val parser = PcmStreamParser(ByteArrayInputStream(bytes))
        val header = parser.readHeader()
        assertEquals(48_000, header.sampleRate)
        assertEquals(2, header.channels)
        assertEquals(ShellContract.DIRECT_PLAN_SPLIT, header.plan)

        val first = parser.readFrame()!!
        assertEquals(1_000_000L, first.ptsUs)
        assertEquals(2, first.frames)
        assertArrayEquals(shortArrayOf(1, -1, 32767, -32768), first.pcm.copyOf(4))

        val second = parser.readFrame()!!
        assertEquals(1_020_000L, second.ptsUs)
        assertEquals(ShellContract.PCM_FLAG_GAP or ShellContract.PCM_FLAG_RIGHT_SILENCED, second.flags)
        assertEquals(1, second.frames)
        assertArrayEquals(shortArrayOf(7, 0), second.pcm.copyOf(2))

        assertNull(parser.readFrame())
    }

    @Test
    fun `stream cut inside a frame is a protocol error`() {
        val bytes = stream {
            writeHeader(48_000, 1, ShellContract.DIRECT_PLAN_VOICE_CALL)
            writeFrame(5L, 0, shortArrayOf(1, 2, 3, 4), 4)
        }
        val parser = PcmStreamParser(ByteArrayInputStream(bytes.copyOf(bytes.size - 3)))
        parser.readHeader()
        assertThrows(PcmProtocolException::class.java) { parser.readFrame() }
        val noHeader = PcmStreamParser(ByteArrayInputStream(bytes.copyOf(5)))
        assertThrows(PcmProtocolException::class.java) { noHeader.readHeader() }
    }

    @Test
    fun `foreign stream is rejected at the header`() {
        val scrcpyCodecId = byteArrayOf(0x6f, 0x70, 0x75, 0x73, 0, 0, 0, 0, 0, 0, 0, 0)
        assertThrows(PcmProtocolException::class.java) { PcmStreamParser(ByteArrayInputStream(scrcpyCodecId)).readHeader() }
    }

    @Test
    fun `frame length that splits a frame across channels is rejected`() {
        val bytes = stream {
            writeHeader(48_000, 2, ShellContract.DIRECT_PLAN_MESSENGER)
            writeFrame(5L, 0, shortArrayOf(1, 2, 3), 3)
        }
        val parser = PcmStreamParser(ByteArrayInputStream(bytes))
        parser.readHeader()
        assertThrows(PcmProtocolException::class.java) { parser.readFrame() }
    }
}
