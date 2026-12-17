package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutdoorSportBlockTest {
    private val deviceId = byteArrayOf(1, 2, 3, 4, -3, 2, 0x84.toByte())
    private val block = byteArrayOf(1, 2, 3, 4, -3, 2, 1, 0, 0x20, 0x30, 0x11, 0x22)

    @Test
    fun separatesValidityFromBodyAndKeepsIndependentCursors() {
        val parsed = requireNotNull(OutdoorSportBlock.decode(deviceId, block))
        block.fill(0)
        assertEquals(listOf(0x20, 0x30), parsed.header.validityBytes)
        val body = parsed.body()
        assertTrue(body.isReadOnly)
        assertEquals(2, body.remaining())
        assertEquals(0x2211, body.short.toInt())
        assertEquals(0, body.remaining())
        assertEquals(0, parsed.body().position())
    }

    @Test
    fun matchesBothEncodingsForEachVerifiedOutdoorCode() {
        for (code in listOf(1, 2, 4, 5, 15)) {
            deviceId[6] = (0x80 or (code shl 2)).toByte()
            block[6] = code.toByte()
            assertEquals(code, OutdoorSportBlock.decode(deviceId, block)?.id?.sportTypeCode)
        }
    }

    @Test
    fun rejectsMissingBodyAndOtherKindsOfInput() {
        for (length in 0..10) assertNull(OutdoorSportBlock.decode(deviceId, block.copyOf(length)))
        assertNull(OutdoorSportBlock.decode(deviceId, deviceId + block))
        assertNull(OutdoorSportBlock.decode(block.copyOf(7), block))
        deviceId[6] = 0x85.toByte()
        assertNull(OutdoorSportBlock.decode(deviceId, block))
    }
}
