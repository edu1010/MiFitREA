package dev.mifitrea.data.sportrecord

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class OutdoorSportReportTest {
    private val id = byteArrayOf(42, 0, 0, 0, -4, 3, 0x85.toByte())
    private fun report(version: Int = 3): ByteArray {
        id[5] = version.toByte()
        val b = ByteBuffer.allocate(when (version) { 1 -> 99; 2 -> 101; else -> 109 })
            .order(ByteOrder.LITTLE_ENDIAN)
        b.put(id, 0, 6).put(1).put(0)
        b.put(0xf8.toByte()).put(0xb8.toByte()).put(0).put(0x18)
        b.putInt(100).putInt(200).putInt(100).putInt(350).putShort(12)
        b.putInt(42, 567).put(48, 115).put(49, 160.toByte()).put(50, 80)
        if (version >= 2) b.putShort(99, 24)
        if (version == 3) b.putInt(101, 90)
        return b.array()
    }

    @Test
    fun readsValidFieldsInTheirOwnSlots() {
        val parsed = requireNotNull(OutdoorSportReport.decode(id, report()))
        assertEquals(OutdoorSportReport(1, 3, 42, -4, 100, 200, 100, 350, 12, 567, 115, 160, 80, 24, 90), parsed)
    }

    @Test
    fun absentFieldsDoNotShiftValuesOrBecomeZero() {
        val block = report()
        block[8] = 0
        block[9] = 0x10
        block[11] = 0
        val parsed = requireNotNull(OutdoorSportReport.decode(id, block))
        assertNull(parsed.startRaw)
        assertNull(parsed.steps)
        assertNull(parsed.averageHeartRate)
        assertEquals(160, parsed.maximumHeartRate)
        assertNull(parsed.totalCaloriesRaw)
        assertNull(parsed.validDurationRaw)
    }

    @Test
    fun versionControlsOptionalTailEvenWithSpareBitsSet() {
        val one = requireNotNull(OutdoorSportReport.decode(id, report(1)))
        assertNull(one.totalCaloriesRaw)
        assertNull(one.validDurationRaw)
        val two = requireNotNull(OutdoorSportReport.decode(id, report(2)))
        assertEquals(24, two.totalCaloriesRaw)
        assertNull(two.validDurationRaw)
    }

    @Test
    fun requiresExactSizeAndMatchingSource() {
        for (v in 1..3) {
            val bytes = report(v)
            for (size in bytes.indices) assertNull(OutdoorSportReport.decode(id, bytes.copyOf(size)))
            assertNull(OutdoorSportReport.decode(id, bytes + 0))
            for (i in 0..6) {
                val bad = bytes.copyOf().apply { this[i] = 77 }
                assertNull(OutdoorSportReport.decode(id, bad))
            }
        }
    }

    @Test
    fun acceptsOnlyOutdoorReportsWithKnownLayout() {
        val bytes = report()
        for (category in 0..255) {
            val code = (category ushr 2) and 31
            id[6] = category.toByte()
            bytes[6] = code.toByte()
            val result = OutdoorSportReport.decode(id, bytes)
            if (category in listOf(0x85, 0x89, 0x91, 0x95)) assertNotNull(result) else assertNull(result)
        }
        assertNull(OutdoorSportReport.decode(id.copyOf(6), bytes))
    }
}
