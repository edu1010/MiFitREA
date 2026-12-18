package dev.mifitrea.data.bandprotocol.health

import dev.mifitrea.data.bandprotocol.daily.MinuteSample
import dev.mifitrea.data.bandprotocol.daily.NightSleep
import dev.mifitrea.data.bandprotocol.daily.NightSleepReport
import dev.mifitrea.data.bandprotocol.daily.SleepStatePoint
import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId
import dev.mifitrea.ui.health.DayActivity
import dev.mifitrea.ui.health.SleepStage
import dev.mifitrea.ui.health.TimedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Valores inventados; no proceden de ningún registro. */
class BandHealthAdapterTest {
    private val day0 = 1_700_000_000L - 1_700_000_000L % 86400 // medianoche UTC

    private val samples = listOf(
        MinuteSample(day0, steps = 10, heartRate = 70, spo2 = 98, stress = 30),
        MinuteSample(day0 + 60, steps = null, heartRate = 0, spo2 = 0, stress = 0xFF),
        MinuteSample(day0 + 120, steps = 5, heartRate = 0xFF, spo2 = 101, stress = 0),
        MinuteSample(day0 + 86400, steps = null),
    )

    @Test
    fun seriesDropAbsenceSentinels() {
        assertEquals(listOf(TimedValue(Instant.ofEpochSecond(day0), 70.0)), BandHealthAdapter.heartRate(samples))
        assertEquals(listOf(TimedValue(Instant.ofEpochSecond(day0), 98.0)), BandHealthAdapter.spo2(samples))
        assertEquals(
            listOf(TimedValue(Instant.ofEpochSecond(day0), 30.0), TimedValue(Instant.ofEpochSecond(day0 + 120), 0.0)),
            BandHealthAdapter.stress(samples),
        )
    }

    @Test
    fun dailyStepsKeepMissingDayNull() {
        val start = LocalDate.ofEpochDay(day0 / 86400)
        assertEquals(
            listOf(DayActivity(start, steps = 15), DayActivity(start.plusDays(1), steps = null)),
            BandHealthAdapter.dailyActivity(samples, ZoneOffset.UTC),
        )
    }

    private fun night(states: List<SleepStatePoint>, total: Int = 82, bed: Long = 1_700_000_000, wake: Long = 1_700_025_200) = NightSleep(
        FitnessFileId.of(bed, 4, 2, sport = false, dataType = 3, fileType = 0),
        NightSleepReport(total, 70, 60, 1, 2, 420, bed, wake, 50, 40, 2, 90, 240, 80, 10, 85),
        states,
        truncatedTail = false,
    )

    private val points = listOf(SleepStatePoint(1_700_000_000, 1), SleepStatePoint(1_700_003_600, 2), SleepStatePoint(1_700_010_000, 9))

    @Test
    fun sleepWithoutVerifiedCodesHasNoSpans() {
        val conv = BandHealthAdapter.nightSleep(night(points))!!
        assertTrue(conv.night.spans.isEmpty())
        assertEquals(3, conv.unmappedSpans)
        assertEquals(ZoneOffset.ofHours(1), conv.night.zone)
        assertEquals(82, conv.night.score)
        assertEquals(Instant.ofEpochSecond(1_700_025_200), conv.night.inBedEnd)
    }

    @Test
    fun sleepWithExplicitCodeMap() {
        val conv = BandHealthAdapter.nightSleep(night(points, total = 0), mapOf(1 to SleepStage.LIGHT, 2 to SleepStage.DEEP))!!
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP), conv.night.spans.map { it.stage })
        assertEquals(Instant.ofEpochSecond(1_700_010_000), conv.night.spans[1].end)
        assertEquals(1, conv.unmappedSpans)
        assertNull(conv.night.score)
    }

    @Test
    fun incoherentSleepIntervalIsRejected() {
        assertNull(BandHealthAdapter.nightSleep(night(emptyList(), bed = 2000, wake = 1000)))
    }
}
