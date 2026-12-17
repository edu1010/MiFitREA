package dev.mifitrea.ui.scale

import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Invented readings only. */
class ScaleModelTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 17)
    private val spanish = Locale.forLanguageTag("es-ES")
    private val english = Locale.US

    private fun reading(id: String, at: String, kg: Double, extra: Map<ScaleMetric, Double> = emptyMap()) =
        ScaleReading(id, Instant.parse(at), madrid, ScaleOrigin.MANUAL, mapOf(ScaleMetric.WEIGHT to kg) + extra)

    @Test
    fun theReportListsTheTwentyFiveIndicatorsOnce() {
        assertEquals(25, ReportMetrics.size)
        assertEquals(ScaleMetric.entries.toSet(), ReportMetrics.map { it.metric }.toSet())
        assertEquals(24, TrendMetrics.size)
    }

    @Test
    fun theDemoReadingCarriesAllIndicatorsExceptOnOneSparseDay() {
        val demo = ScaleDemo.readings(today, madrid)
        assertEquals(25, demo.maxOf(::indicatorCount))
        assertEquals(2, demo.minOf(::indicatorCount)) // weight and BMI only
        assertTrue(demo.all { it.origin == ScaleOrigin.DEMO })
    }

    @Test
    fun unitsConvertBothWaysAndOnlyChangeTheDisplay() {
        assertEquals(154.3, fromKg(70.0, WeightUnit.LB), 0.05)
        assertEquals(70.0, toKg(fromKg(70.0, WeightUnit.LB), WeightUnit.LB), 1e-9)
        assertEquals("70,0", formatNumber(ScaleMetric.WEIGHT, 70.0, WeightUnit.KG, spanish))
        assertEquals("154.3", formatNumber(ScaleMetric.WEIGHT, 70.0, WeightUnit.LB, english))
        // Percentages and indices ignore the unit.
        assertEquals("23.2", formatNumber(ScaleMetric.FAT_PERCENT, 23.2, WeightUnit.LB, english))
    }

    @Test
    fun numbersUseThePrecisionOfTheirKind() {
        assertEquals("1,500", formatNumber(ScaleMetric.BMR, 1500.0, WeightUnit.KG, english))
        assertEquals("0.82", formatNumber(ScaleMetric.WAIST_HIP_RATIO, 0.82, WeightUnit.KG, english))
        assertEquals("6", formatNumber(ScaleMetric.VISCERAL_FAT, 6.0, WeightUnit.KG, english))
        assertEquals("+0.5", formatNumber(ScaleMetric.MUSCLE_ADJUSTMENT, 0.5, WeightUnit.KG, english))
        assertEquals("-1.2", formatNumber(ScaleMetric.WEIGHT_ADJUSTMENT, -1.2, WeightUnit.KG, english))
        assertEquals("0.0", formatNumber(ScaleMetric.WEIGHT_ADJUSTMENT, 0.01, WeightUnit.KG, english))
    }

    @Test
    fun valuesCarryTheirUnit() {
        val labels = UnitLabels("kg", "lb", "lpm", "kcal", "años")
        assertEquals("70,0 kg", valueText(ScaleMetric.WEIGHT, 70.0, WeightUnit.KG, spanish, labels))
        assertEquals("23,2 %", valueText(ScaleMetric.FAT_PERCENT, 23.2, WeightUnit.KG, spanish, labels))
        assertEquals("64 lpm", valueText(ScaleMetric.HEART_RATE, 64.0, WeightUnit.KG, spanish, labels))
        assertEquals("22,9 kg/m²", valueText(ScaleMetric.BMI, 22.9, WeightUnit.KG, spanish, labels))
        assertEquals("82", valueText(ScaleMetric.SCORE, 82.0, WeightUnit.KG, spanish, labels))
    }

    @Test
    fun bmiBandsFollowTheAdultLimits() {
        assertEquals(BmiBand.LOW, bmiBand(18.4))
        assertEquals(BmiBand.NORMAL, bmiBand(18.5))
        assertEquals(BmiBand.NORMAL, bmiBand(24.9))
        assertEquals(BmiBand.OVERWEIGHT, bmiBand(25.0))
        assertEquals(BmiBand.OBESE, bmiBand(30.0))
        assertEquals(0f, bmiPosition(10.0), 0f)
        assertEquals(1f, bmiPosition(60.0), 0f)
        assertEquals(0.5f, bmiPosition(27.5), 1e-6f)
    }

    @Test
    fun periodsCoverDayWeekAndCalendarMonth() {
        val day = LocalDate.of(2026, 3, 31)
        assertEquals(day..day, periodRange(Period.DAY, day))
        assertEquals(LocalDate.of(2026, 3, 25)..day, periodRange(Period.WEEK, day))
        assertEquals(LocalDate.of(2026, 3, 1)..day, periodRange(Period.MONTH, day))
        assertEquals(LocalDate.of(2026, 2, 28), shiftAnchor(Period.MONTH, day, -1))
        assertEquals(LocalDate.of(2026, 3, 24), shiftAnchor(Period.WEEK, day, -1))
    }

    @Test
    fun readingsBelongToTheirLocalDay() {
        // 23:30 UTC is already the next day in Madrid.
        val late = reading("late", "2026-12-16T23:30:00Z", 70.0)
        val noon = reading("noon", "2026-12-17T11:00:00Z", 71.0)
        val day = LocalDate.of(2026, 12, 17)
        assertEquals(listOf("late", "noon"), readingsIn(listOf(noon, late), day..day).map { it.id })
        val grouped = groupByDay(listOf(late, noon))
        assertEquals(listOf(day), grouped.map { it.first })
        assertEquals(listOf("noon", "late"), grouped.single().second.map { it.id })
    }

    @Test
    fun linesStopAtGapsAndMissingValuesAreNotPoints() {
        val readings = listOf(
            reading("a", "2026-12-01T08:00:00Z", 70.0),
            reading("b", "2026-12-02T08:00:00Z", 70.2, mapOf(ScaleMetric.FAT_PERCENT to 20.0)),
            reading("c", "2026-12-09T08:00:00Z", 69.5),
        )
        assertEquals(listOf(listOf("a", "b"), listOf("c")), splitByGap(series(readings, ScaleMetric.WEIGHT)).map { run -> run.map { it.reading.id } })
        assertEquals(1, series(readings, ScaleMetric.FAT_PERCENT).size)
        assertEquals(emptyList<List<SeriesPoint>>(), splitByGap(emptyList()))
        assertEquals(listOf(3), splitByGap(series(readings, ScaleMetric.WEIGHT), Duration.ofDays(30)).map { it.size })
    }

    @Test
    fun touchPicksTheNearestPoint() {
        val xs = listOf(10f, 50f, 90f)
        assertEquals(0, nearestIndex(xs, -20f))
        assertEquals(1, nearestIndex(xs, 40f))
        assertEquals(2, nearestIndex(xs, 75f))
        assertEquals(1, nearestIndex(listOf(30f, 70f, 70f), 70f)) // first of equals
        assertNull(nearestIndex(emptyList(), 5f))
    }

    @Test
    fun axisHandlesSinglePointsAndFlatSeries() {
        assertNull(valueRange(emptyList()))
        val flat = valueRange(listOf(70.0, 70.0))!!
        assertTrue(flat.low < 70.0 && flat.high > 70.0)
        val spread = valueRange(listOf(60.0, 70.0))!!
        assertEquals(59.0, spread.low, 1e-9)
        assertEquals(71.0, spread.high, 1e-9)
        val from = Instant.parse("2026-12-01T00:00:00Z")
        val to = Instant.parse("2026-12-03T00:00:00Z")
        assertEquals(0.5f, fraction(from.plus(Duration.ofDays(1)), from, to), 0f)
        assertEquals(0.5f, fraction(from, from, from), 0f)
    }

    @Test
    fun changeNeedsTwoPoints() {
        val readings = listOf(
            reading("a", "2026-12-01T08:00:00Z", 70.0),
            reading("b", "2026-12-08T08:00:00Z", 69.2),
        )
        assertNull(change(series(readings.take(1), ScaleMetric.WEIGHT)))
        assertEquals(-0.8, change(series(readings, ScaleMetric.WEIGHT))!!.delta, 1e-9)
    }

    @Test
    fun decimalsAcceptACommaOrAPointButNotBoth() {
        assertEquals(70.5, parseDecimal("70,5")!!, 0.0)
        assertEquals(70.5, parseDecimal(" 70.5 ")!!, 0.0)
        assertNull(parseDecimal("1.234,5"))
        assertNull(parseDecimal("7e1"))
        assertNull(parseDecimal("-5"))
        assertNull(parseDecimal(""))
        assertNull(parseDecimal("abc"))
    }

    @Test
    fun manualEntryIsValidatedInTheChosenUnit() {
        assertEquals(ManualInput.Valid(72.4, null), validateManual("72,4", "", WeightUnit.KG))
        val pounds = validateManual("160", "175", WeightUnit.LB) as ManualInput.Valid
        assertEquals(72.57, pounds.kg, 0.01)
        assertEquals(175.0, pounds.heightCm!!, 0.0)
        assertEquals(
            ManualInput.Invalid(setOf(InputError.WEIGHT_EMPTY)),
            validateManual("  ", "", WeightUnit.KG),
        )
        assertEquals(
            ManualInput.Invalid(setOf(InputError.WEIGHT_NOT_A_NUMBER, InputError.HEIGHT_RANGE)),
            validateManual("x", "20", WeightUnit.KG),
        )
        assertEquals(ManualInput.Invalid(setOf(InputError.WEIGHT_RANGE)), validateManual("1", "", WeightUnit.KG))
        assertEquals(ManualInput.Invalid(setOf(InputError.WEIGHT_RANGE)), validateManual("301", "", WeightUnit.KG))
        assertEquals(ManualInput.Invalid(setOf(InputError.HEIGHT_NOT_A_NUMBER)), validateManual("70", "1,7m", WeightUnit.KG))
        assertTrue(validateManual("2", "", WeightUnit.KG) is ManualInput.Valid)
        assertFalse(validateManual("0", "", WeightUnit.KG) is ManualInput.Valid)
    }

    @Test
    fun theTargetMustBePlausible() {
        assertEquals(68.0, validateGoal("68", WeightUnit.KG)!!, 0.0)
        assertEquals(68.04, validateGoal("150", WeightUnit.LB)!!, 0.01)
        assertNull(validateGoal("5000", WeightUnit.KG))
        assertNull(validateGoal("x", WeightUnit.KG))
    }

    @Test
    fun goalProgressWorksLosingAndGaining() {
        val losing = goalProgress(startKg = 80.0, currentKg = 76.0, goalKg = 72.0)
        assertEquals(0.5f, losing.fraction, 1e-6f)
        assertEquals(4.0, losing.remainingKg, 1e-9)
        assertFalse(losing.reached)
        assertTrue(goalProgress(80.0, 71.5, 72.0).reached)
        val gaining = goalProgress(startKg = 60.0, currentKg = 63.0, goalKg = 66.0)
        assertEquals(0.5f, gaining.fraction, 1e-6f)
        assertFalse(gaining.reached)
        assertTrue(goalProgress(60.0, 66.5, 66.0).reached)
        assertEquals(0f, goalProgress(80.0, 85.0, 72.0).fraction, 0f)
        assertTrue(goalProgress(70.0, 70.0, 70.0).reached)
    }

    @Test
    fun routesFormAStack() {
        var stack = Routes.HOME
        assertFalse(Routes.canPop(stack))
        stack = Routes.push(stack, Routes.REPORT)
        stack = Routes.push(stack, Routes.REPORT) // no duplicate on top
        stack = Routes.push(stack, Routes.METRIC)
        assertEquals("home,report,metric", stack)
        assertEquals(Routes.METRIC, Routes.top(stack))
        stack = Routes.pop(Routes.pop(stack))
        assertEquals(Routes.HOME, stack)
        assertEquals(Routes.HOME, Routes.pop(stack))
    }
}
