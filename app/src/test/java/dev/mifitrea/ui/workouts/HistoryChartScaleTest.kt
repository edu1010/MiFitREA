package dev.mifitrea.ui.workouts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

class HistoryChartScaleTest {
    private fun minutes(value: Long) = Duration.ofMinutes(value)

    @Test
    fun axisEndsOnARoundEvenNumberOfMinutes() {
        assertEquals(minutes(50), activityAxis(minutes(41)))
        assertEquals(minutes(60), activityAxis(minutes(60)))
        assertEquals(minutes(90), activityAxis(minutes(60).plusSeconds(1)))
        assertEquals(minutes(2), activityAxis(Duration.ofSeconds(1)))
        assertEquals(minutes(2880), activityAxis(minutes(1500)))
        assertNull(activityAxis(null))
        assertNull(activityAxis(Duration.ZERO))
    }

    @Test
    fun zeroAndUnknownTimeHaveNoBar() {
        assertEquals(0f, barHeight(Duration.ZERO, minutes(50), 100f, 3f), 0f)
        assertEquals(0f, barHeight(null, minutes(50), 100f, 3f), 0f)
        assertEquals(0f, barHeight(minutes(10), null, 100f, 3f), 0f)
    }

    @Test
    fun barsShareOneScale() {
        assertEquals(50f, barHeight(minutes(25), minutes(50), 100f, 3f), 0.001f)
        assertEquals(100f, barHeight(minutes(50), minutes(50), 100f, 3f), 0.001f)
        assertEquals(3f, barHeight(Duration.ofSeconds(1), minutes(50), 100f, 3f), 0f)
    }

    @Test
    fun dayLabelsNeverOverlap() {
        for (days in 28..31) {
            for (labelWidth in listOf(12f, 24f, 48f, 100f)) {
                val slot = 280f / days
                val ticks = dayTicks(days, slot, labelWidth, 8f)
                val centres = ticks.map {
                    ((it - 0.5f) * slot).coerceIn(labelWidth / 2, 280f - labelWidth / 2)
                }
                assertEquals(1, ticks.first())
                assertEquals(days, ticks.last())
                centres.zipWithNext().forEach { (a, b) -> assertTrue("$ticks", b - a >= labelWidth + 7.99f) }
            }
        }
    }

    @Test
    fun widerSlotsGiveMoreReferences() {
        assertEquals(listOf(1, 8, 15, 22, 30), dayTicks(30, 280f / 30, 40f, 8f))
        assertTrue(dayTicks(30, 280f / 30, 14f, 8f).size >= 5)
        assertEquals(emptyList<Int>(), dayTicks(0, 10f, 10f, 2f))
    }
}
