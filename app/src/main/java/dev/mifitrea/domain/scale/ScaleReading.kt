package dev.mifitrea.domain.scale

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

enum class ScaleMetric {
    WEIGHT, HEART_RATE, BMI, SCORE, WATER_MASS, WATER_PERCENT, FAT_PERCENT, FAT_MASS,
    PROTEIN_MASS, PROTEIN_PERCENT, MUSCLE_MASS, MUSCLE_PERCENT, BONE_MASS, BONE_PERCENT,
    VISCERAL_FAT, BMR, LEAN_MASS, BODY_TYPE, WAIST_HIP_RATIO, BODY_AGE, SKELETAL_MUSCLE,
    WEIGHT_ADJUSTMENT, MUSCLE_ADJUSTMENT, FAT_ADJUSTMENT, STANDARD_WEIGHT,
}

enum class ScaleOrigin { DEVICE, MANUAL, IMPORTED, DEMO }

/** Canonical masses are in kg. Percentages use 0..100. Missing indicators are absent. */
data class ScaleReading(
    val id: String,
    val at: Instant,
    val zone: ZoneId,
    val origin: ScaleOrigin,
    val values: Map<ScaleMetric, Double>,
    val bodyType: String? = null,
    val calculated: Set<ScaleMetric> = emptySet(),
) {
    init {
        require(id.isNotBlank())
        require(values.getValue(ScaleMetric.WEIGHT) > 0)
        require(ScaleMetric.BODY_TYPE !in values)
        require(values.keys.containsAll(calculated))
        require(bodyType == null || bodyType.isNotBlank())
        values.forEach { (key, value) ->
            require(value.isFinite())
            when (key) {
                ScaleMetric.WEIGHT_ADJUSTMENT, ScaleMetric.MUSCLE_ADJUSTMENT, ScaleMetric.FAT_ADJUSTMENT -> Unit
                ScaleMetric.WATER_PERCENT, ScaleMetric.FAT_PERCENT, ScaleMetric.MUSCLE_PERCENT,
                ScaleMetric.BONE_PERCENT, ScaleMetric.PROTEIN_PERCENT -> require(value in 0.0..100.0)
                ScaleMetric.HEART_RATE, ScaleMetric.BMI -> require(value > 0)
                else -> require(value >= 0)
            }
        }
    }

    companion object {
        fun manual(id: String, at: Instant, zone: ZoneId, kg: Double, heightCm: Double?): ScaleReading {
            val fields = mutableMapOf(ScaleMetric.WEIGHT to kg)
            if (heightCm != null) {
                require(heightCm.isFinite() && heightCm > 0)
                val metres = heightCm / 100
                fields[ScaleMetric.BMI] = kg / (metres * metres)
            }
            return ScaleReading(
                id, at, zone, ScaleOrigin.MANUAL, fields,
                calculated = if (heightCm != null) setOf(ScaleMetric.BMI) else emptySet(),
            )
        }
    }
}

/** Synthetic examples stay in memory and never enter the measurement database. */
object ScaleDemo {
    fun readings(today: LocalDate, zone: ZoneId): List<ScaleReading> =
        (41 downTo 0).filter { it % 4 != 2 }.map { day ->
            val weight = 68.2 + day * 0.028 + 0.36 * sin(day * 0.93)
            val fat = 23.2 + 0.4 * sin(day * 0.3)
            val fields = run {
                buildMap<ScaleMetric, Double> {
                    put(ScaleMetric.WEIGHT, weight)
                    put(ScaleMetric.BMI, weight / (1.72 * 1.72))
                    if (day == 3) return@buildMap
                    put(ScaleMetric.HEART_RATE, (64 + day % 8).toDouble())
                    put(ScaleMetric.SCORE, 82.0)
                    put(ScaleMetric.WATER_MASS, weight * 0.53)
                    put(ScaleMetric.WATER_PERCENT, 53.0)
                    put(ScaleMetric.FAT_PERCENT, fat)
                    put(ScaleMetric.FAT_MASS, weight * fat / 100)
                    put(ScaleMetric.PROTEIN_MASS, weight * 0.17)
                    put(ScaleMetric.PROTEIN_PERCENT, 17.0)
                    put(ScaleMetric.MUSCLE_MASS, weight * (96 - fat) / 100)
                    put(ScaleMetric.MUSCLE_PERCENT, 96 - fat)
                    put(ScaleMetric.BONE_MASS, weight * 0.04)
                    put(ScaleMetric.BONE_PERCENT, 4.0)
                    put(ScaleMetric.VISCERAL_FAT, 6.0)
                    put(ScaleMetric.BMR, 1500.0)
                    put(ScaleMetric.LEAN_MASS, weight * (100 - fat) / 100)
                    put(ScaleMetric.WAIST_HIP_RATIO, 0.82)
                    put(ScaleMetric.BODY_AGE, 32.0)
                    put(ScaleMetric.SKELETAL_MUSCLE, 26.0)
                    put(ScaleMetric.WEIGHT_ADJUSTMENT, 67 - weight)
                    put(ScaleMetric.MUSCLE_ADJUSTMENT, 0.5)
                    put(ScaleMetric.FAT_ADJUSTMENT, 66.5 - weight)
                    put(ScaleMetric.STANDARD_WEIGHT, 67.0)
                }
            }
            val date = today.minusDays(day.toLong())
            ScaleReading(
                "example-$date", date.atStartOfDay(zone).toInstant().plusSeconds(7 * 3600L),
                zone, ScaleOrigin.DEMO, fields, bodyType = if (day == 3) null else "B",
                calculated = setOf(ScaleMetric.BMI),
            )
        }
}
