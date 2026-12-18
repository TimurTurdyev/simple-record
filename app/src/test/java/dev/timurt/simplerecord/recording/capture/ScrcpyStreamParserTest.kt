package dev.timurt.simplerecord.recording.capture

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class ScrcpyStreamParserTest {

    private class StreamBuilder {
        private val bytes = ByteArrayOutputStream()
        private val out = DataOutputStream(bytes)

        fun codec(id: Int) = apply { out.writeInt(id) }

        fun packet(ptsAndFlags: Long, payload: ByteArray) = apply {
            out.writeLong(ptsAndFlags)
            out.writeInt(payload.size)
            out.write(payload)
        }

        fun raw(vararg b: Int) = apply { b.forEach { out.writeByte(it) } }

        fun parser() = ScrcpyStreamParser(ByteArrayInputStream(bytes.toByteArray()))
    }

    private val config = byteArrayOf(1, 2, 3)
    private val audio = byteArrayOf(9, 8, 7, 6)

    private fun expectProtocolError(block: () -> Unit) {
        try {
            block()
            fail("expected ScrcpyProtocolException")
        } catch (_: ScrcpyProtocolException) {
        }
    }

    @Test
    fun `reads config then media packets with pts and flags`() {
        val parser = StreamBuilder()
            .codec(ScrcpyStreamParser.CODEC_ID_OPUS)
            .packet(ScrcpyStreamParser.FLAG_CONFIG, config)
            .packet(20_000L or ScrcpyStreamParser.FLAG_KEY_FRAME, audio)
            .packet(40_000L, audio)
            .parser()

        assertEquals(ScrcpyStreamParser.CODEC_ID_OPUS, parser.readCodecId())
        val cfg = parser.readPacket()!!
        assertTrue(cfg.isConfig)
        assertEquals(0L, cfg.ptsUs)
        assertArrayEquals(config, cfg.data)

        val first = parser.readPacket()!!
        assertFalse(first.isConfig)
        assertTrue(first.isKeyFrame)
        assertEquals(20_000L, first.ptsUs)

        val second = parser.readPacket()!!
        assertFalse(second.isKeyFrame)
        assertEquals(40_000L, second.ptsUs)

        assertNull(parser.readPacket())
    }

    @Test
    fun `disabled stream and config error are reported`() {
        expectProtocolError { StreamBuilder().codec(0).parser().readCodecId() }
        expectProtocolError { StreamBuilder().codec(1).parser().readCodecId() }
        expectProtocolError { StreamBuilder().parser().readCodecId() }
    }

    @Test
    fun `rejects zero and oversized packets`() {
        val zero = StreamBuilder().codec(ScrcpyStreamParser.CODEC_ID_OPUS).raw(0x40, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0).parser()
        zero.readCodecId()
        expectProtocolError { zero.readPacket() }

        val huge = StreamBuilder().codec(ScrcpyStreamParser.CODEC_ID_OPUS).raw(0x40, 0, 0, 0, 0, 0, 0, 0, 0, 0x10, 0, 1).parser()
        huge.readCodecId()
        expectProtocolError { huge.readPacket() }
    }

    @Test
    fun `media before config is a protocol error`() {
        val parser = StreamBuilder().codec(ScrcpyStreamParser.CODEC_ID_OPUS).packet(1_000L, audio).parser()
        parser.readCodecId()
        expectProtocolError { parser.readPacket() }
    }

    @Test
    fun `truncation inside header or payload is an error, not a clean end`() {
        val inHeader = StreamBuilder().codec(ScrcpyStreamParser.CODEC_ID_OPUS).raw(0x40, 0, 0).parser()
        inHeader.readCodecId()
        expectProtocolError { inHeader.readPacket() }

        val inPayload = StreamBuilder().codec(ScrcpyStreamParser.CODEC_ID_OPUS)
            .raw(0x40, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 10, 1, 2).parser()
        inPayload.readCodecId()
        expectProtocolError { inPayload.readPacket() }
    }

    @Test
    fun `session packets are skipped without payload`() {
        val parser = StreamBuilder()
            .codec(ScrcpyStreamParser.CODEC_ID_OPUS)
            .raw(0x80, 0, 0, 0, 0, 0, 0x04, 0, 0, 0, 0x03, 0)
            .packet(ScrcpyStreamParser.FLAG_CONFIG, config)
            .parser()
        parser.readCodecId()
        assertTrue(parser.readPacket()!!.isConfig)
        assertNull(parser.readPacket())
    }
}
