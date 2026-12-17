package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OutdoorSportBodyPrefixTest {
    private val fixedPrefix = byteArrayOf(
        0, 0, 0x20, 0x41, // 10.0 as a little-endian float
        0x78, 0x56, 0x34, 0xf2.toByte(), // Signed little-endian start
        2, 0, 0, 0, // Declared sample count
    )

    @Test
    fun versionOneStartsSamplesImmediatelyAfterTheFixedPrefix() {
        val block = block(1, fixedPrefix + byteArrayOf(0x20))
        val prefix = OutdoorSportBodyPrefix.decode(block)

        assertEquals(OutdoorSportBodyPrefix(10f, 0xf2345678.toInt().toLong(), 2, null, 12), prefix)
        assertEquals(0x20.toByte(), block.body().get(12))
    }

    @Test
    fun versionTwoReadsPauseBeforeTheFirstSample() {
        val block = block(2, fixedPrefix + byteArrayOf(0x20, 0x37))
        val prefix = checkNotNull(OutdoorSportBodyPrefix.decode(block))

        assertEquals(OutdoorSportSummaryStatus(true, 128), prefix.summaryStatus)
        assertEquals(13, prefix.samplesOffsetInBody)
        assertEquals(0x37.toByte(), block.body().get(13))
    }

    @Test
    fun rejectsTruncatedPrefixesAndAcceptsACompletePrefixWithoutSamples() {
        for (size in 1 until fixedPrefix.size) {
            assertNull(OutdoorSportBodyPrefix.decode(block(1, fixedPrefix.copyOf(size))))
        }
        assertNull(OutdoorSportBodyPrefix.decode(block(2, fixedPrefix)))
        assertNotNull(OutdoorSportBodyPrefix.decode(block(1, fixedPrefix)))
        assertNotNull(OutdoorSportBodyPrefix.decode(block(2, fixedPrefix + byteArrayOf(0x20))))
    }

    @Test
    fun rejectsNegativeDeclaredSampleCount() {
        val invalid = fixedPrefix.copyOf().apply { this[11] = 0xff.toByte() }

        assertNull(OutdoorSportBodyPrefix.decode(block(1, invalid)))
    }

    private fun block(version: Byte, body: ByteArray): OutdoorSportBlock {
        val deviceId = byteArrayOf(0, 0, 0, 0, 0, version, 0x84.toByte())
        val header = byteArrayOf(0, 0, 0, 0, 0, version, 1, 0, 0, 0)
        return checkNotNull(OutdoorSportBlock.decode(deviceId, header + body))
    }
}
