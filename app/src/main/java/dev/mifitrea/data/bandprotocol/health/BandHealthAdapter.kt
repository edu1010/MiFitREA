package dev.mifitrea.data.bandprotocol.health

import dev.mifitrea.data.bandprotocol.daily.DailyHypotheses
import dev.mifitrea.data.bandprotocol.daily.MinuteSample
import dev.mifitrea.data.bandprotocol.daily.NightSleep
import dev.mifitrea.ui.health.DayActivity
import dev.mifitrea.ui.health.SleepNight
import dev.mifitrea.ui.health.SleepSpan
import dev.mifitrea.ui.health.SleepStage
import dev.mifitrea.ui.health.TimedValue
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/*
 * Convierte la salida de los decodificadores diarios a los tipos de ui/health/HealthData.kt. Depende de las
 * hipótesis de [DailyHypotheses] (marcas Unix, valores de ausencia, códigos de sueño): no conectar a datos
 * reales hasta contrastarlas. Ausencia = null o lista vacía, nunca 0. No toca data/health.
 */
object BandHealthAdapter {
    /** Supone [DailyHypotheses.TIMESTAMP_IS_UNIX_UTC]. */
    private fun instant(second: Long): Instant = Instant.ofEpochSecond(second)

    fun heartRate(samples: List<MinuteSample>): List<TimedValue> =
        series(samples) { s -> s.heartRate?.takeIf { it !in DailyHypotheses.ABSENT_HEART_RATE } }

    fun spo2(samples: List<MinuteSample>): List<TimedValue> =
        series(samples) { s -> s.spo2?.takeIf { it in DailyHypotheses.VALID_SPO2 } }

    fun stress(samples: List<MinuteSample>): List<TimedValue> =
        series(samples) { s -> s.stress?.takeIf { it in DailyHypotheses.VALID_STRESS } }

    /**
     * Pasos por día local en [zone]. Un día sin ningún valor de pasos queda con `steps = null`. Minutos
     * activos y kilocalorías activas no se derivan: su relación con los campos brutos no está verificada.
     */
    fun dailyActivity(samples: List<MinuteSample>, zone: ZoneId): List<DayActivity> =
        samples.groupBy { instant(it.startSecond).atZone(zone).toLocalDate() }
            .toSortedMap()
            .map { (day, list) ->
                val steps = list.mapNotNull { it.steps }
                DayActivity(day, steps = if (steps.isEmpty()) null else steps.sumOf { it.toLong() })
            }

    /**
     * Noche en el huso del identificador. Los tramos con código no incluido en [stages] se omiten y se cuentan
     * en [SleepConversion.unmappedSpans]. Null si el informe no tiene un intervalo coherente.
     */
    fun nightSleep(night: NightSleep, stages: Map<Int, SleepStage> = DailyHypotheses.SLEEP_STATE_CODES): SleepConversion? {
        val r = night.report
        if (r.wakeUpTime < r.bedTime) return null
        val zone = ZoneOffset.ofTotalSeconds((night.id.timezoneQuarterHours * 900).coerceIn(-18 * 3600, 18 * 3600))
        val bed = instant(r.bedTime)
        val wake = instant(r.wakeUpTime)
        val points = night.states.filter { it.time in r.bedTime..r.wakeUpTime }.sortedBy { it.time }
        val spans = ArrayList<SleepSpan>()
        var unmapped = 0
        for ((i, p) in points.withIndex()) {
            val end = if (i + 1 < points.size) points[i + 1].time else r.wakeUpTime
            val stage = stages[p.code]
            if (stage == null) {
                unmapped++
                continue
            }
            if (end > p.time) spans += SleepSpan(stage, instant(p.time), instant(end))
        }
        // Hipótesis sin verificar: 0 significa «sin puntuación».
        val score = r.totalScore.takeIf { it in 1..100 }
        return SleepConversion(
            SleepNight(day = wake.atZone(zone).toLocalDate(), inBedStart = bed, inBedEnd = wake, zone = zone, spans = spans, score = score),
            unmappedSpans = unmapped,
        )
    }

    private fun series(samples: List<MinuteSample>, value: (MinuteSample) -> Int?): List<TimedValue> {
        val seen = HashSet<Long>()
        return samples.mapNotNull { s ->
            val v = value(s) ?: return@mapNotNull null
            if (!seen.add(s.startSecond)) return@mapNotNull null
            TimedValue(instant(s.startSecond), v.toDouble())
        }.sortedBy { it.time }
    }
}

data class SleepConversion(val night: SleepNight, val unmappedSpans: Int)
