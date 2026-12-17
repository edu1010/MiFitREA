package dev.mifitrea.data.sportrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutdoorSportSummaryStatusTest {
    @Test
    fun normalizesState32OnlyWhenPaused() {
        assertEquals(OutdoorSportSummaryStatus(true, 128), OutdoorSportSummaryStatus.decode(byteArrayOf(0x20), 2))
        assertEquals(OutdoorSportSummaryStatus(false, 32), OutdoorSportSummaryStatus.decode(byteArrayOf(0xa0.toByte()), 2))
    }

    @Test
    fun preservesOtherStateCodesWithoutThePauseBit() {
        assertEquals(OutdoorSportSummaryStatus(true, 0), OutdoorSportSummaryStatus.decode(byteArrayOf(0), 2))
        assertEquals(OutdoorSportSummaryStatus(false, 127), OutdoorSportSummaryStatus.decode(byteArrayOf(-1), 127))
    }

    @Test
    fun rejectsMissingOrConcatenatedFields() {
        assertNull(OutdoorSportSummaryStatus.decode(byteArrayOf(), 2))
        assertNull(OutdoorSportSummaryStatus.decode(byteArrayOf(0x20, 0), 2))
    }

    @Test
    fun rejectsOldAndOutOfRangeVersions() {
        for (version in intArrayOf(-1, 0, 1, 128)) {
            assertNull(OutdoorSportSummaryStatus.decode(byteArrayOf(0x20), version))
        }
    }
}
