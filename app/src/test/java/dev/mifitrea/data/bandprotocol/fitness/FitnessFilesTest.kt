package dev.mifitrea.data.bandprotocol.fitness

import dev.mifitrea.data.sportrecord.FitnessAssemblyError
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32

/** Construcción de segmentos sintéticos del canal 5, compartida con otras pruebas. */
object SyntheticFitness {
    fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
    fun le32(v: Long) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    /** id + cuerpo + CRC-32 IEEE en little-endian, partido en [parts] segmentos `total · seq`. */
    fun segments(id: FitnessFileId, body: ByteArray, parts: Int = 1, corruptCrc: Boolean = false): List<ByteArray> {
        val content = id.bytes() + body
        var crc = CRC32().apply { update(content) }.value
        if (corruptCrc) crc = crc xor 1
        val stream = content + le32(crc)
        val size = (stream.size + parts - 1) / parts
        return (0 until parts).map { i ->
            le16(parts) + le16(i + 1) + stream.copyOfRange(minOf(i * size, stream.size), minOf((i + 1) * size, stream.size))
        }
    }

    fun file(id: FitnessFileId, body: ByteArray = byteArrayOf(0)): FitnessFile {
        val a = FitnessSegmentAssembler()
        val steps = segments(id, body).map { a.accept(it) }
        return (steps.last() as FitnessSegmentStep.Complete).file
    }
}

class FitnessFilesTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun decodesDailyIdentifier() {
        val id = FitnessFileId.decode(bytes(0x80, 0x51, 0x01, 0x00, 0xFC, 0x02, 0x0C))!!
        assertEquals(86400L, id.timestamp)
        assertEquals(-4, id.timezoneQuarterHours)
        assertEquals(2, id.version)
        assertFalse(id.isSport)
        assertEquals(DailyDataType.NIGHT_SLEEP, id.dailyType)
        assertEquals(0, id.fileType)
        assertEquals("80510100fc020c", id.key)
        assertNull(id.sportRecordId())
    }

    @Test
    fun sportIdentifierDelegatesToSportRecordId() {
        val id = FitnessFileId.of(0xF0000000L, 4, 2, sport = true, dataType = 1, fileType = 0)
        assertTrue(id.isSport)
        assertNull(id.dailyType)
        assertEquals(0x84, id.bytes()[6].toInt() and 0xFF)
        val sport = id.sportRecordId()!!
        assertEquals(0xF0000000L, sport.timestamp)
        assertEquals(1, sport.sportTypeCode)
    }

    @Test
    fun buildsAndSplitsIdentifiers() {
        val a = FitnessFileId.of(1000, 0, 1, sport = false, dataType = 6, fileType = 0)
        val b = FitnessFileId.of(2000, 8, 3, sport = false, dataType = 0, fileType = 1)
        assertEquals(DailyDataType.MANUAL_MEASURE, a.dailyType)
        assertEquals(listOf(a, b), FitnessFileId.splitConcatenated(a.bytes() + b.bytes()))
        assertEquals(emptyList<FitnessFileId>(), FitnessFileId.splitConcatenated(ByteArray(0)))
        assertNull(FitnessFileId.splitConcatenated(ByteArray(8)))
        assertNull(FitnessFileId.decode(ByteArray(6)))
        assertNull(DailyDataType.fromCode(1))
    }

    @Test
    fun assemblesMultiSegmentFile() {
        val id = FitnessFileId.of(1000, 0, 1, sport = false, dataType = 6, fileType = 0)
        val body = bytes(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        val a = FitnessSegmentAssembler()
        val steps = SyntheticFitness.segments(id, body, parts = 3).map { a.accept(it) }
        assertEquals(FitnessSegmentStep.Pending(1, 3, false), steps[0])
        val file = (steps[2] as FitnessSegmentStep.Complete).file
        assertEquals(id, file.id)
        assertArrayEquals(body, file.body())
        assertNull(file.outdoorSportBlock())
    }

    @Test
    fun rejectsBadCrc() {
        val id = FitnessFileId.of(1000, 0, 1, sport = false, dataType = 6, fileType = 0)
        val a = FitnessSegmentAssembler()
        val step = SyntheticFitness.segments(id, bytes(1, 2), corruptCrc = true).map { a.accept(it) }.last()
        assertEquals(FitnessSegmentStep.Rejected(FitnessAssemblyError.CRC_MISMATCH), step)
    }

    @Test
    fun sportFileReachesExistingOutdoorReader() {
        val id = FitnessFileId.of(1000, 4, 2, sport = true, dataType = 1, fileType = 0)
        // Byte saltado, validez 0x20 0x30 y dos bytes de cuerpo, como en FitnessDataAssemblerTest.
        val file = SyntheticFitness.file(id, bytes(0, 0x20, 0x30, 0x11, 0x22))
        val block = file.outdoorSportBlock()!!
        assertEquals(listOf(0x20, 0x30), block.header.validityBytes)
        assertEquals(0x2211, block.body().short.toInt())
    }
}
