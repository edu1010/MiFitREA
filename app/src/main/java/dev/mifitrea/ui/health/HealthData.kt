package dev.mifitrea.ui.health

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Types for the health series that the band will deliver later. Nothing here reads a device: the
 * screen takes a [HealthData] and shows only what it holds. A missing value is null or an absent
 * list, never zero. Units: steps, minutes, kcal, bpm, percent (0..100), points.
 */

/** Where a [HealthData] came from. Demo data is never mixed with the others. */
enum class HealthOrigin { DEVICE, IMPORTED, DEMO }

/** Daily activity totals (accumulated over the day, not added to workouts). */
data class DayActivity(
    val day: LocalDate,
    val steps: Long? = null,
    val activeMinutes: Int? = null,
    val activeKcal: Double? = null,
) {
    init {
        steps?.let { require(it >= 0) }
        activeMinutes?.let { require(it >= 0) }
        activeKcal?.let { require(it >= 0) }
    }
}

enum class SleepStage { AWAKE, LIGHT, DEEP, REM }

data class SleepSpan(val stage: SleepStage, val start: Instant, val end: Instant) {
    init { require(!end.isBefore(start)) { "fin anterior al inicio" } }
    val duration: Duration get() = Duration.between(start, end)
}

/** One night. [day] is the day of waking up. Spans are ordered, inside the bed interval. */
data class SleepNight(
    val day: LocalDate,
    val inBedStart: Instant,
    val inBedEnd: Instant,
    val zone: ZoneId,
    val spans: List<SleepSpan>,
    /** Provider score 0..100 when it gives one; never computed here. */
    val score: Int? = null,
    /** Provider latency to fall asleep, when known. */
    val latency: Duration? = null,
) {
    init {
        require(!inBedEnd.isBefore(inBedStart)) { "fin anterior al inicio" }
        score?.let { require(it in 0..100) }
    }
}

data class TimedValue(val time: Instant, val value: Double)

enum class EffortLevel { LOW, MEDIUM, HIGH }

data class VitalityDay(val day: LocalDate, val points: Int, val byLevel: Map<EffortLevel, Int> = emptyMap()) {
    init { require(points >= 0) }
}

/** Daily goals chosen by the user. */
data class HealthGoals(val steps: Int = 8000, val activeMinutes: Int = 30, val activeKcal: Int = 300) {
    init { require(steps > 0 && activeMinutes > 0 && activeKcal > 0) }
}

/**
 * Series for the Health tab. Every list may be empty; the screen then says the data is pending.
 * [zone] groups the days and formats the clock times of the series.
 */
data class HealthData(
    val origin: HealthOrigin,
    val zone: ZoneId,
    val updatedAt: Instant? = null,
    val activity: List<DayActivity> = emptyList(),
    val sleep: List<SleepNight> = emptyList(),
    val heartRate: List<TimedValue> = emptyList(),
    val spo2: List<TimedValue> = emptyList(),
    val stress: List<TimedValue> = emptyList(),
    val vitality: List<VitalityDay> = emptyList(),
)

/** Invented series for the local demo mode. They do not come from any record. */
object HealthDemo {
    fun data(today: LocalDate, zone: ZoneId): HealthData {
        val days = (6 downTo 0L).map { today.minusDays(it) }
        fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toInstant()

        val activity = days.mapIndexed { i, d ->
            DayActivity(d, steps = 4200L + 900L * ((i * 3) % 7), activeMinutes = 18 + (i * 7) % 35, activeKcal = 180.0 + 35.0 * ((i * 5) % 6))
        }
        val sleep = days.mapIndexed { i, d ->
            val bed = at(d.minusDays(1), 23, (i * 11) % 40)
            var t = bed.plusSeconds(600)
            val pattern = listOf(
                SleepStage.LIGHT to 50L, SleepStage.DEEP to 70L, SleepStage.LIGHT to 40L, SleepStage.REM to 30L,
                SleepStage.AWAKE to 5L, SleepStage.LIGHT to 60L, SleepStage.DEEP to 35L, SleepStage.REM to 45L, SleepStage.LIGHT to 55L,
            )
            val spans = pattern.map { (stage, minutes) ->
                SleepSpan(stage, t, t.plusSeconds(minutes * 60)).also { t = it.end }
            }
            SleepNight(d, bed, t.plusSeconds(300), zone, spans, score = 70 + (i * 4) % 20, latency = Duration.ofMinutes(10))
        }
        val today0 = at(today, 0)
        val hr = (0 until 24 * 4).map { TimedValue(today0.plusSeconds(it * 900L), 58.0 + (it % 24) * 1.5 + if (it in 40..48) 30.0 else 0.0) }
        val spo2 = (0 until 12).map { TimedValue(today0.plusSeconds(it * 7200L), 94.0 + it % 5) }
        val stress = (0 until 24).map { TimedValue(today0.plusSeconds(it * 3600L), 20.0 + (it * 13) % 70) }
        val vitality = days.mapIndexed { i, d ->
            val low = 10 + i; val mid = 8 + (i * 3) % 9; val high = (i * 5) % 7
            VitalityDay(d, low + mid + high, mapOf(EffortLevel.LOW to low, EffortLevel.MEDIUM to mid, EffortLevel.HIGH to high))
        }
        return HealthData(HealthOrigin.DEMO, zone, updatedAt = at(today, 8), activity, sleep, hr, spo2, stress, vitality)
    }
}
