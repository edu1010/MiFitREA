package dev.mifitrea.data.bandprotocol.transport

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tramas sintéticas escritas a mano. Ningún byte procede de una pulsera real. */
class SppTransportTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** DATA, seq 7, carga 01 02, CRC-16/ARC 0x5180 en little-endian. */
    private val dataFrame = bytes(0xA5, 0xA5, 0x03, 0x07, 0x02, 0x00, 0x80, 0x51, 0x01, 0x02)

    /** DATA, seq 0, carga L2 canal 5 / WRITE / AA, CRC 0xEE91. */
    private val l2Frame = bytes(0xA5, 0xA5, 0x03, 0x00, 0x03, 0x00, 0x91, 0xEE, 0x05, 0x01, 0xAA)

    @Test
    fun crc16ArcCheckValue() {
        assertEquals(0xBB3D, Crc16Arc.compute("123456789".toByteArray()))
        assertEquals(0, Crc16Arc.compute(ByteArray(0)))
    }

    @Test
    fun encodesHeaderLittleEndian() {
        assertArrayEquals(dataFrame, SppFrameCodec.encode(SppFrame(SppFrameType.DATA, 7, bytes(1, 2))))
    }

    @Test
    fun encodesFrxInHighNibble() {
        val encoded = SppFrameCodec.encode(SppFrame(SppFrameType.ACK, 0x80, frx = 1))
        assertArrayEquals(bytes(0xA5, 0xA5, 0x11, 0x80, 0, 0, 0, 0), encoded)
        val decoded = (SppFrameCodec.decode(encoded) as SppDecode.Ok).frame
        assertEquals(1, decoded.frx)
        assertEquals(SppFrameType.ACK, decoded.type)
        assertEquals(0x80, decoded.sequence)
    }

    @Test
    fun decodesHandBuiltFrame() {
        val frame = (SppFrameCodec.decode(dataFrame) as SppDecode.Ok).frame
        assertEquals(SppFrame(SppFrameType.DATA, 7, bytes(1, 2)), frame)
    }

    @Test
    fun decodeRejectsBadInputs() {
        assertEquals(SppDecode.Error(SppFrameError.TOO_SHORT), SppFrameCodec.decode(bytes(0xA5, 0xA5, 3)))
        assertEquals(SppDecode.Error(SppFrameError.BAD_MAGIC), SppFrameCodec.decode(dataFrame.copyOf().also { it[1] = 0x5A }))
        assertEquals(SppDecode.Error(SppFrameError.LENGTH_MISMATCH), SppFrameCodec.decode(dataFrame + 0))
        assertEquals(SppDecode.Error(SppFrameError.CRC_MISMATCH), SppFrameCodec.decode(dataFrame.copyOf().also { it[9] = 3 }))
        assertEquals(SppDecode.Error(SppFrameError.UNKNOWN_TYPE), SppFrameCodec.decode(dataFrame.copyOf().also { it[2] = 0x07 }))
    }

    @Test
    fun streamReassemblesByteByByte() {
        val a = SppStreamAssembler()
        val out = (dataFrame + l2Frame).flatMap { a.feed(byteArrayOf(it)) }
        assertEquals(2, out.size)
        assertEquals(7, out[0].sequence)
        assertEquals(0, a.pendingBytes)
        assertEquals(0L, a.discardedBytes)
    }

    @Test
    fun streamResynchronisesAfterGarbageAndBadCrc() {
        val a = SppStreamAssembler()
        val corrupted = dataFrame.copyOf().also { it[8] = 0x7F }
        val out = a.feed(bytes(0x00, 0xA5, 0x13) + corrupted + bytes(0x5A) + l2Frame)
        assertEquals(1, out.size)
        assertArrayEquals(bytes(5, 1, 0xAA), out[0].payload())
        assertEquals(1, a.rejectedFrames)
        assertTrue(a.discardedBytes > 0)
    }

    @Test
    fun streamSkipsFakeHeaderWithOversizedLength() {
        val a = SppStreamAssembler(maxPayload = 16)
        val fake = bytes(0xA5, 0xA5, 0x03, 0x00, 0xFF, 0x7F, 0x00, 0x00)
        val out = a.feed(fake + dataFrame)
        assertEquals(listOf(SppFrame(SppFrameType.DATA, 7, bytes(1, 2))), out)
    }

    @Test
    fun streamKeepsIncompleteFrame() {
        val a = SppStreamAssembler()
        assertTrue(a.feed(dataFrame.copyOfRange(0, 9)).isEmpty())
        assertEquals(9, a.pendingBytes)
        assertEquals(1, a.feed(dataFrame.copyOfRange(9, 10)).size)
        a.feed(bytes(0xA5))
        assertEquals(1, a.pendingBytes)
        a.reset()
        assertEquals(0, a.pendingBytes)
    }

    @Test
    fun l1CommandRoundTripWithTlv() {
        // START_RSP · MPS = 0x0200 · TX_WIN = 8 · tipo desconocido 0x30 vacío.
        val payload = bytes(0x02, 0x02, 0x02, 0x00, 0x00, 0x02, 0x03, 0x02, 0x00, 0x08, 0x00, 0x30, 0x00, 0x00)
        val cmd = L1Command.decode(payload)!!
        assertEquals(L1CommandCode.START_RSP, cmd.knownCode)
        assertEquals(512, cmd.mps)
        assertEquals(8, cmd.txWindow)
        assertNull(cmd.sendTimeout)
        assertNull(cmd.config[2].knownType)
        assertArrayEquals(payload, cmd.encode())
        val built = L1Command(L1CommandCode.START_RSP.code, listOf(L1ConfigTlv.u16(L1ConfigType.MPS, 512), L1ConfigTlv.u16(L1ConfigType.TX_WIN, 8), L1ConfigTlv(0x30, ByteArray(0))))
        assertEquals(cmd, built)
        assertEquals(SppFrameType.CMD, cmd.toFrame(1).type)
    }

    @Test
    fun l1CommandRejectsTruncatedTlv() {
        assertNull(L1Command.decode(ByteArray(0)))
        assertNull(L1Command.decode(bytes(0x02, 0x02, 0x02)))
        assertNull(L1Command.decode(bytes(0x02, 0x02, 0x02, 0x00, 0x00)))
        assertEquals(L1Command(1), L1Command.decode(bytes(0x01)))
    }

    @Test
    fun l2PacketFromFrame() {
        val frame = (SppFrameCodec.decode(l2Frame) as SppDecode.Ok).frame
        val packet = L2Packet.fromFrame(frame)!!
        assertEquals(L2Channel.FILE_FITNESS, packet.channel)
        assertEquals(L2OpCode.WRITE, packet.opCode)
        assertFalse(packet.isEncrypted)
        assertArrayEquals(bytes(0xAA), packet.payload())
        assertArrayEquals(l2Frame, SppFrameCodec.encode(packet.toFrame(0)))
        assertNull(L2Packet.fromFrame(SppFrame(SppFrameType.CMD, 0, bytes(5, 1))))
    }

    @Test
    fun l2PacketKeepsUnknownCodesAndChecksMps() {
        val p = L2Packet.decode(bytes(0x40, 0x09, 1, 2, 3))!!
        assertNull(p.channel)
        assertNull(p.opCode)
        assertEquals(0x40, p.channelCode)
        assertTrue(p.fitsIn(5))
        assertFalse(p.fitsIn(4))
        assertNull(L2Packet.decode(bytes(1)))
        assertTrue(L2Packet(L2Channel.PB, L2OpCode.WRITE_ENC).isEncrypted)
    }
}
