package dev.mifitrea.ui.charts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic samples only. */
class HeartRateScaleTest {
    private fun segment(vararg samples: Pair<Long, Int>) =
        ChartHeartRateSegment(samples.map { ChartHeartRateSample(it.first, it.second) })

    @Test
    fun emptySeriesHasNoStats() {
        assertNull(heartRateStats(emptyList()))
        assertNull(heartRateStats(cleanHeartRate(listOf(segment(), segment(0L to 0)))))
    }

    @Test
    fun absentValuesSplitAndSegmentsAreOrderedByTime() {
        val cleaned = cleanHeartRate(
            listOf(
                segment(50L to 100),
                segment(30L to 120, 10L to 90, 20L to 0),
            ),
        )
        assertEquals(listOf(10L, 30L, 50L), cleaned.map { it.samples.single().timeMillis })
    }

    @Test
    fun statsUseRecordedSamplesOnly() {
        val stats = heartRateStats(listOf(segment(10L to 90, 20L to 130), segment(60L to 110)))
        assertEquals(HeartRateStats(10L, 60L, 90, 130, 3), stats)
    }

    @Test
    fun domainCoversSessionSamplesAndPauses() {
        val stats = HeartRateStats(10L, 60L, 90, 130, 3)
        assertEquals(ChartTimeRange(10L, 60L), timeDomain(stats, null, emptyList()))
        assertEquals(
            ChartTimeRange(0L, 80L),
            timeDomain(stats, ChartTimeRange(0L, 50L), listOf(ChartTimeRange(70L, 80L))),
        )
        // A range that ends before it starts is ignored.
        assertEquals(
            ChartTimeRange(10L, 60L),
            timeDomain(stats, ChartTimeRange(500L, 0L), emptyList()),
        )
    }

    @Test
    fun timeFractionReachesBothEndsAndCentresAnInstant() {
        val domain = ChartTimeRange(100L, 300L)
        assertEquals(0f, domain.fractionOf(100L), 0f)
        assertEquals(0.5f, domain.fractionOf(200L), 0f)
        assertEquals(1f, domain.fractionOf(300L), 0f)
        assertEquals(0.5f, ChartTimeRange(100L, 100L).fractionOf(100L), 0f)
    }

    @Test
    fun axisHasRoundBoundsContainingTheData() {
        for ((low, high) in listOf(120 to 120, 98 to 152, 1 to 300, 60 to 61, 300 to 300)) {
            val axis = bpmAxis(low, high)
            assertTrue(axis.lower in 0 until low || axis.lower == 0)
            assertTrue(axis.upper > high)
            assertTrue(axis.ticks.size in 2..6)
            assertEquals(axis.upper, axis.ticks.last())
        }
        assertEquals(BpmAxis(80, 160, 20), bpmAxis(98, 152))
        assertEquals(0f, BpmAxis(80, 160, 20).fractionOf(80), 0f)
        assertEquals(1f, BpmAxis(80, 160, 20).fractionOf(160), 0f)
    }
}
