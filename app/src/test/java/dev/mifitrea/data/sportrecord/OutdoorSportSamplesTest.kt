package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutdoorSportSamplesTest {
    @Test
    fun readsUnsignedPulseAndRelativeEndTimeFromBothVersions() {
        for (version in byteArrayOf(1, 2)) {
            val bytes = byteArrayOf(1, 152.toByte(), 2, 3, 4, 201.toByte(), 5, 6)
            val data = block(version, 0x8c.toByte(), 0x88.toByte(), bytes)
            val result = checkNotNull(OutdoorSportSamples.decode(data))

            assertEquals(listOf(OutdoorSportSample(1, 152), OutdoorSportSample(2, 201)), result.samples)
            assertTrue(result.hasAllDeclaredSamples)
        }
    }

    @Test
    fun consumesPresentGroupEvenWhenItsPulseIsInvalid() {
        val data = block(2, 0x08, 0x80.toByte(), byteArrayOf(152.toByte(), 6, 201.toByte(), 7))
        val result = checkNotNull(OutdoorSportSamples.decode(data))

        assertEquals(listOf(OutdoorSportSample(1, null), OutdoorSportSample(2, null)), result.samples)
        assertTrue(result.hasAllDeclaredSamples)
    }

    @Test
    fun onlyReturnsCompleteSamplesFromATruncatedTail() {
        val data = block(1, 0x0c, 0x08, byteArrayOf(80, 2, 90))
        val result = checkNotNull(OutdoorSportSamples.decode(data))

        assertEquals(2, result.declaredSampleCount)
        assertEquals(listOf(OutdoorSportSample(1, 80)), result.samples)
        assertFalse(result.hasAllDeclaredSamples)
    }

    @Test
    fun handlesZeroWidthWithoutExpandingTheDeclaredCount() {
        assertNull(OutdoorSportSamples.decode(block(1, 0, 0, byteArrayOf())))
        val empty = checkNotNull(OutdoorSportSamples.decode(block(2, 0, 0, byteArrayOf(), count = 0)))
        assertTrue(empty.hasAllDeclaredSamples)
    }

    private fun block(
        version: Byte,
        firstValidity: Byte,
        secondValidity: Byte,
        samples: ByteArray,
        count: Byte = 2,
    ): OutdoorSportBlock {
        val deviceId = byteArrayOf(0, 0, 0, 0, 0, version, 0x84.toByte())
        val header = byteArrayOf(0, 0, 0, 0, 0, version, 1, 0, firstValidity, secondValidity)
        val fixedPrefix = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, count, 0, 0, 0)
        val summary = if (version.toInt() == 2) byteArrayOf(0x20) else byteArrayOf()
        return checkNotNull(OutdoorSportBlock.decode(deviceId, header + fixedPrefix + summary + samples))
    }
}
