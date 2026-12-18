package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Synthetic segments only. Identifier and body values are invented. */
class FitnessDataAssemblerTest {
    private val deviceId = byteArrayOf(1, 2, 3, 4, -3, 2, 0x84.toByte())
    private val body = byteArrayOf(0, 0x20, 0x30, 0x11, 0x22)

    private fun le32(v: Long) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()
    private fun crcLe(content: ByteArray) = le32(CRC32().apply { update(content) }.value)

    private fun segment(total: Int, sequence: Int, payload: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(4 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(total.toShort()).putShort(sequence.toShort()).put(payload).array()

    /** Splits [stream] into [parts] segments, the last one possibly shorter. */
    private fun split(stream: ByteArray, parts: Int): List<ByteArray> {
        val size = (stream.size + parts - 1) / parts
        return (0 until parts).map { i ->
            segment(parts, i + 1, stream.copyOfRange(minOf(i * size, stream.size), minOf((i + 1) * size, stream.size)))
        }
    }

    private fun stream(content: ByteArray = deviceId + body) = content + crcLe(content)

    private fun FitnessDataAssembler.feed(segments: List<ByteArray>): FitnessAssemblyStep =
        segments.map { accept(it) }.last()

    private fun complete(step: FitnessAssemblyStep) = (step as FitnessAssemblyStep.Complete).data

    @Test
    fun singleSegmentSplitsIdentifierAndBody() {
        val data = complete(FitnessDataAssembler().accept(segment(1, 1, stream())))
        assertArrayEquals(deviceId, data.deviceId())
        assertArrayEquals(body, data.body())
    }

    @Test
    fun multipleSegmentsIncludingEmptyPayload() {
        val a = FitnessDataAssembler()
        val s = stream()
        val parts = listOf(segment(4, 1, s.copyOfRange(0, 3)), segment(4, 2), segment(4, 3, s.copyOfRange(3, 10)), segment(4, 4, s.copyOfRange(10, s.size)))
        assertEquals(FitnessAssemblyStep.Pending(1, 4), a.accept(parts[0]))
        assertEquals(FitnessAssemblyStep.Pending(2, 4), a.accept(parts[1]))
        assertEquals(FitnessAssemblyStep.Pending(3, 4), a.accept(parts[2]))
        assertArrayEquals(body, complete(a.accept(parts[3])).body())
    }

    @Test
    fun crcIsStandardIeeeLittleEndian() {
        val content = "123456789".toByteArray()
        // Check value of CRC-32/ISO-HDLC: 0xCBF43926, written least significant byte first.
        val frame = segment(1, 1, content + byteArrayOf(0x26, 0x39, 0xF4.toByte(), 0xCB.toByte()))
        assertArrayEquals("123456".toByteArray(), complete(FitnessDataAssembler().accept(frame)).deviceId().copyOf(6))

        val bigEndian = segment(1, 1, content + byteArrayOf(0xCB.toByte(), 0xF4.toByte(), 0x39, 0x26))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.CRC_MISMATCH), FitnessDataAssembler().accept(bigEndian))
    }

    @Test
    fun corruptedPayloadFailsCrc() {
        val s = stream()
        s[8] = (s[8] + 1).toByte()
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.CRC_MISMATCH), FitnessDataAssembler().feed(split(s, 3)))
    }

    @Test
    fun crcCanBeDisabledLikeThePassiveMode() {
        val data = complete(FitnessDataAssembler(crc32Verify = false).accept(segment(1, 1, deviceId + body)))
        assertArrayEquals(body, data.body())
    }

    @Test
    fun rejectsWrongOrder() {
        val parts = split(stream(), 3)
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.SEQUENCE_OUT_OF_ORDER), FitnessDataAssembler().accept(parts[1]))

        val gap = FitnessDataAssembler()
        gap.accept(parts[0])
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.SEQUENCE_OUT_OF_ORDER), gap.accept(parts[2]))

        val repeated = FitnessDataAssembler()
        repeated.accept(parts[0])
        repeated.accept(parts[1])
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.SEQUENCE_OUT_OF_ORDER), repeated.accept(parts[1]))
        // The rejection discarded the partial stream: the last segment alone cannot complete it.
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.SEQUENCE_OUT_OF_ORDER), repeated.accept(parts[2]))
    }

    @Test
    fun newFirstSegmentRestartsAndReportsDiscard() {
        val a = FitnessDataAssembler()
        val parts = split(stream(), 3)
        a.accept(parts[0])
        a.accept(parts[1])
        assertEquals(FitnessAssemblyStep.Pending(1, 3, discardedPartial = true), a.accept(parts[0]))
        a.accept(parts[1])
        assertArrayEquals(body, complete(a.accept(parts[2])).body())
    }

    @Test
    fun rejectsInconsistentCounts() {
        val a = FitnessDataAssembler()
        a.accept(segment(3, 1, byteArrayOf(1)))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.TOTAL_CHANGED), a.accept(segment(4, 2, byteArrayOf(2))))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.SEQUENCE_ABOVE_TOTAL), a.accept(segment(2, 3)))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.INVALID_COUNT), a.accept(segment(0, 0)))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.INVALID_COUNT), a.accept(segment(-1, 1)))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.INVALID_COUNT), a.accept(segment(0x7fff, -2)))
    }

    @Test
    fun rejectsShortSegmentsAndTruncatedStreams() {
        for (n in 0..3) {
            assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.SEGMENT_TOO_SHORT), FitnessDataAssembler().accept(ByteArray(n)))
        }
        // Fewer than CRC + identifier bytes.
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.TRUNCATED), FitnessDataAssembler().accept(segment(1, 1, ByteArray(3))))
        val shortId = deviceId.copyOf(6)
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.TRUNCATED), FitnessDataAssembler().accept(segment(1, 1, shortId + crcLe(shortId))))
        // A stream cut before its last segment never completes.
        val a = FitnessDataAssembler()
        val parts = split(stream(), 3)
        assertTrue(a.accept(parts[0]) is FitnessAssemblyStep.Pending)
        assertTrue(a.accept(parts[1]) is FitnessAssemblyStep.Pending)
    }

    @Test
    fun identifierOnlyGivesEmptyBody() {
        val data = complete(FitnessDataAssembler().accept(segment(1, 1, stream(deviceId))))
        assertEquals(0, data.body().size)
        assertNull(data.outdoorSportBlock())
    }

    @Test
    fun boundsTotalSize() {
        val a = FitnessDataAssembler(maxTotalBytes = 16)
        a.accept(segment(2, 1, ByteArray(10)))
        assertEquals(FitnessAssemblyStep.Rejected(FitnessAssemblyError.TOO_LARGE), a.accept(segment(2, 2, ByteArray(7))))
        val fits = FitnessDataAssembler(maxTotalBytes = 16)
        val s = stream()
        assertEquals(16, s.size)
        assertArrayEquals(body, complete(fits.feed(split(s, 2))).body())
    }

    @Test
    fun recoversAfterRejection() {
        val a = FitnessDataAssembler()
        a.accept(segment(2, 2, byteArrayOf(9)))
        assertArrayEquals(body, complete(a.feed(split(stream(), 2))).body())
    }

    @Test
    fun keepsNoReferenceToCallerArrays() {
        val a = FitnessDataAssembler()
        val first = split(stream(), 2)
        a.accept(first[0])
        first[0].fill(0)
        val data = complete(a.accept(first[1]))
        data.body().fill(0)
        assertArrayEquals(body, data.body())
        assertArrayEquals(deviceId, data.deviceId())
    }

    @Test
    fun connectsToOutdoorSportBlock() {
        val data = complete(FitnessDataAssembler().feed(split(stream(), 3)))
        assertEquals(1, data.sportRecordId()?.sportTypeCode)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, -3, 2, 1, 0, 0x20, 0x30, 0x11, 0x22), data.serverPrefixedBlock())
        val block = requireNotNull(data.outdoorSportBlock())
        assertEquals(listOf(0x20, 0x30), block.header.validityBytes)
        assertEquals(0x2211, block.body().short.toInt())
    }

    @Test
    fun otherDataKindsDoNotReachSportReaders() {
        val daily = deviceId.copyOf().also { it[6] = 0x04 }
        val data = complete(FitnessDataAssembler().accept(segment(1, 1, stream(daily + body))))
        assertNull(data.sportRecordId())
        assertNull(data.serverPrefixedBlock())
        assertNull(data.outdoorSportBlock())
    }
}
