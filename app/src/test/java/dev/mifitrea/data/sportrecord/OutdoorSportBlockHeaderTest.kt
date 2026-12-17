package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutdoorSportBlockHeaderTest {
    private val id = SportRecordId(0xf8563412L, -14, 2, 1)
    private val block = byteArrayOf(
        0x12, 0x34, 0x56, 0xf8.toByte(), -14, 2, 1, 0, 0x19, 0xe2.toByte(), 0x40,
    )

    @Test
    fun locatesBodyAfterTheValidityBytesInBothVerifiedVersions() {
        for (version in 1..2) {
            val data = block.copyOf().apply { this[5] = version.toByte() }
            val expected = OutdoorSportBlockHeader(bodyOffset = 10, validityBytes = listOf(0x19, 0xe2))
            assertEquals(expected, OutdoorSportBlockHeader.decode(data, id.copy(version = version)))
            assertEquals(expected, OutdoorSportBlockHeader.decode(data.copyOf(10), id.copy(version = version)))
        }
    }

    @Test
    fun rejectsEveryTruncatedHeaderLength() {
        for (length in 0 until 10) {
            assertNull(OutdoorSportBlockHeader.decode(block.copyOf(length), id))
        }
    }

    @Test
    fun rejectsAnEmbeddedIdentifierThatDisagreesWithTheReceiver() {
        for (index in intArrayOf(0, 4, 5, 6)) {
            val data = block.copyOf().apply { this[index] = 0 }
            assertNull(OutdoorSportBlockHeader.decode(data, id))
        }
        val deviceEncoding = block.copyOf().apply { this[6] = 0x84.toByte() }
        assertNull(OutdoorSportBlockHeader.decode(deviceEncoding, id))
    }

    @Test
    fun rejectsAnUnverifiedVersionOrSportTypeEvenWithMatchingPrefix() {
        val versionThree = block.copyOf().apply { this[5] = 3 }
        val otherType = block.copyOf().apply { this[6] = 3 }
        assertNull(OutdoorSportBlockHeader.decode(versionThree, id.copy(version = 3)))
        assertNull(OutdoorSportBlockHeader.decode(otherType, id.copy(sportTypeCode = 3)))
    }
}
