package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SportRecordIdTest {
    private val outdoorRecord = byteArrayOf(0x12, 0x34, 0x56, 0xf8.toByte(), -14, 3, 0x84.toByte())

    @Test
    fun decodesUnsignedLittleEndianTimestampAndSignedTimezone() {
        assertEquals(
            SportRecordId(timestamp = 0xf8563412L, timezoneQuarterHours = -14, version = 3, sportTypeCode = 1),
            SportRecordId.decode(outdoorRecord),
        )
    }

    @Test
    fun preservesSignedVersionAndUnmappedSportCode() {
        val identifier = byteArrayOf(-1, -1, -1, -1, 23, -1, 0xfc.toByte())

        assertEquals(
            SportRecordId(timestamp = 0xffff_ffffL, timezoneQuarterHours = 23, version = -1, sportTypeCode = 31),
            SportRecordId.decode(identifier),
        )
    }

    @Test
    fun rejectsTruncatedAndConcatenatedInputs() {
        assertNull(SportRecordId.decode(outdoorRecord.copyOf(6)))
        assertNull(SportRecordId.decode(outdoorRecord.copyOf(8)))
    }

    @Test
    fun rejectsDailyRecordsAndOtherSportFileTypes() {
        val identifier = outdoorRecord.copyOf()
        for (category in intArrayOf(0x04, 0x85, 0x86, 0x87)) {
            identifier[6] = category.toByte()
            assertNull(SportRecordId.decode(identifier))
        }
    }
}
