package dev.mifitrea.data.bandprotocol.health

import dev.mifitrea.data.bandprotocol.daily.DailyActivity
import dev.mifitrea.data.bandprotocol.daily.MinuteSample
import dev.mifitrea.data.bandprotocol.daily.NightSleep
import dev.mifitrea.data.health.BandHealthBatch
import dev.mifitrea.data.health.BandHealthFetch
import dev.mifitrea.data.health.BandHealthPending
import dev.mifitrea.data.health.BandHealthSource
import dev.mifitrea.data.health.DemoBandHealthSource
import dev.mifitrea.data.health.HealthProvenance
import dev.mifitrea.ui.health.HealthOrigin
import dev.mifitrea.ui.health.SleepNight
import dev.mifitrea.ui.health.SleepStage
import java.time.Instant
import java.time.ZoneId

/*
 * Puente entre las lecturas diarias ya decodificadas y el repositorio de salud.
 *
 * Todo lo que producen los decodificadores descansa en supuestos sin verificar (DailyHypotheses). Por eso el
 * puente no entrega nada salvo que exista una [DailyValidation] que declare, para un firmware concreto, qué
 * supuestos se han contrastado. Hoy no hay ninguna en producción: sin ella la fuente responde «pendiente» y ni
 * siquiera pide lecturas. Lo no validado queda ausente (nunca 0) y nunca sale con origen DEMO.
 */

/** Cada supuesto que hay que haber contrastado con datos reales antes de usar lo que depende de él. */
enum class DailyCheck {
    /** Las marcas de tiempo son segundos Unix UTC. */
    TIMESTAMPS,

    /** Disposición del registro por minuto: numeración de bits, validez y grupos por versión. */
    ACTIVITY_LAYOUT,
    STEPS,

    /** Incluye los valores de pulso que significan «sin medida». */
    HEART_RATE,
    SPO2,
    STRESS,

    /** Disposición del informe nocturno e instantes de acostarse y levantarse. */
    SLEEP_TIMES,

    /** El huso del identificador en cuartos de hora. */
    SLEEP_TIMEZONE,

    /** Los códigos de estado de sueño, dados en [DailyValidation.sleepCodes]. */
    SLEEP_STAGES,
    SLEEP_SCORE,
}

/**
 * Lo contrastado para un firmware. [reference] identifica la nota o prueba que lo respalda. Solo se usan los
 * ficheros cuya versión de formato esté en [activityVersions] o [sleepVersions].
 */
data class DailyValidation(
    val firmware: String,
    val reference: String,
    val checks: Set<DailyCheck>,
    val activityVersions: Set<Int> = emptySet(),
    val sleepVersions: Set<Int> = emptySet(),
    val sleepCodes: Map<Int, SleepStage> = emptyMap(),
) {
    init {
        require(firmware.isNotBlank()) { "firmware sin indicar" }
        require(reference.isNotBlank()) { "validación sin referencia" }
    }

    private fun activity(check: DailyCheck) = activityVersions.isNotEmpty() &&
        checks.containsAll(listOf(DailyCheck.TIMESTAMPS, DailyCheck.ACTIVITY_LAYOUT, check))

    val stepsEnabled: Boolean get() = activity(DailyCheck.STEPS)
    val heartRateEnabled: Boolean get() = activity(DailyCheck.HEART_RATE)
    val spo2Enabled: Boolean get() = activity(DailyCheck.SPO2)
    val stressEnabled: Boolean get() = activity(DailyCheck.STRESS)

    /**
     * El sueño exige también las fases: la pantalla calcula el tiempo dormido a partir de ellas, así que una
     * noche sin fases se vería como cero minutos.
     */
    val sleepEnabled: Boolean
        get() = sleepVersions.isNotEmpty() && sleepCodes.isNotEmpty() && checks.containsAll(
            listOf(DailyCheck.TIMESTAMPS, DailyCheck.SLEEP_TIMES, DailyCheck.SLEEP_TIMEZONE, DailyCheck.SLEEP_STAGES),
        )

    val anyEnabled: Boolean
        get() = stepsEnabled || heartRateEnabled || spo2Enabled || stressEnabled || sleepEnabled

    /** Todo lo que el puente sabe entregar está validado; solo entonces puede avanzar la marca. */
    val isComplete: Boolean
        get() = stepsEnabled && heartRateEnabled && spo2Enabled && stressEnabled && sleepEnabled &&
            DailyCheck.SLEEP_SCORE in checks
}

/**
 * De dónde vienen unas lecturas. [authenticatedSession] solo debe ser true cuando el transporte ha completado
 * una sesión autenticada con la pulsera. [deviceRef] es una referencia local: nunca una MAC ni un número de serie.
 */
data class BandReadingOrigin(val authenticatedSession: Boolean, val deviceRef: String?, val firmware: String?) {
    init {
        require(deviceRef == null || !MAC.containsMatchIn(deviceRef)) { "la referencia no puede ser una MAC" }
        require(deviceRef != DemoBandHealthSource.DEMO_DEVICE) { "la demo no pasa por este puente" }
    }

    private companion object {
        val MAC = Regex("(?i)[0-9a-f]{2}([:-]?)([0-9a-f]{2}\\1){4}[0-9a-f]{2}")
    }
}

/**
 * Ficheros diarios ya decodificados. El lector debe entregar todos los ficheros de cada día que toque: los pasos
 * son un total del día y el repositorio conserva el mayor, no suma entregas. [completeUntil] es el instante hasta
 * el que todo lo anunciado por la pulsera se leyó y decodificó; null si falta algo.
 */
data class DecodedDaily(
    val origin: BandReadingOrigin,
    val receivedAt: Instant,
    val completeUntil: Instant?,
    val activity: List<DailyActivity> = emptyList(),
    val sleep: List<NightSleep> = emptyList(),
)

sealed interface DailyRead {
    data class Ready(val data: DecodedDaily) : DailyRead
    data class Pending(val reason: BandHealthPending) : DailyRead
}

/** Quien lee y decodifica. Este paquete no hace E/S: la implementación con Bluetooth queda fuera. */
fun interface BandDailyReader {
    suspend fun read(since: Instant?): DailyRead
}

/** Transformación pura de lecturas validadas a un lote del repositorio. */
object BandDailyBridge {
    /**
     * [since] es la marca anterior. La nueva solo avanza si [validation] está completa y no se ha descartado
     * ningún fichero ni noche; si no, se mantiene, de modo que una validación posterior pueda volver a pedirlo.
     */
    fun toBatch(data: DecodedDaily, validation: DailyValidation, since: Instant?, zone: ZoneId): BandHealthBatch {
        var dropped = false

        val files = data.activity.filter {
            val usable = !it.id.isSport && it.id.version in validation.activityVersions
            if (!usable || it.truncatedTail || it.overflow) dropped = true
            usable
        }
        val minutes = mergeMinutes(files)

        val nights = LinkedHashMap<Instant, SleepNight>()
        for (night in data.sleep.sortedBy { it.id.timestamp }) {
            val converted = if (validation.sleepEnabled && night.id.version in validation.sleepVersions && !night.truncatedTail) {
                BandHealthAdapter.nightSleep(night, validation.sleepCodes)
            } else {
                null
            }
            // Una noche con códigos sin significado quedaría incompleta y parecería más corta: se omite entera.
            if (converted == null || converted.unmappedSpans > 0 || converted.night.spans.isEmpty()) {
                dropped = true
                continue
            }
            val score = converted.night.score.takeIf { DailyCheck.SLEEP_SCORE in validation.checks }
            nights[converted.night.inBedStart] = converted.night.copy(score = score)
        }

        val complete = validation.isComplete && !dropped && data.completeUntil != null
        return BandHealthBatch(
            origin = HealthOrigin.DEVICE,
            provenance = HealthProvenance(data.origin.deviceRef, data.origin.firmware, data.receivedAt),
            until = if (complete) data.completeUntil!! else since ?: Instant.EPOCH,
            activity = if (validation.stepsEnabled) {
                BandHealthAdapter.dailyActivity(minutes, zone).filter { it.steps != null }
            } else {
                emptyList()
            },
            sleep = nights.values.toList(),
            heartRate = if (validation.heartRateEnabled) BandHealthAdapter.heartRate(minutes) else emptyList(),
            spo2 = if (validation.spo2Enabled) BandHealthAdapter.spo2(minutes) else emptyList(),
            stress = if (validation.stressEnabled) BandHealthAdapter.stress(minutes) else emptyList(),
        )
    }

    /** Un minuto por marca: ficheros solapados no suman dos veces y manda el valor presente más reciente. */
    private fun mergeMinutes(files: List<DailyActivity>): List<MinuteSample> {
        val merged = LinkedHashMap<Long, MinuteSample>()
        for (file in files.sortedBy { it.id.timestamp }) {
            for (sample in file.samples) {
                val old = merged[sample.startSecond]
                merged[sample.startSecond] = if (old == null) {
                    sample
                } else {
                    sample.copy(
                        steps = sample.steps ?: old.steps,
                        heartRate = sample.heartRate ?: old.heartRate,
                        spo2 = sample.spo2 ?: old.spo2,
                        stress = sample.stress ?: old.stress,
                    )
                }
            }
        }
        return merged.values.sortedBy { it.startSecond }
    }
}

/**
 * Fuente del repositorio sobre [BandDailyReader]. Comparte identificador con la fuente «no disponible», así que
 * conserva la misma marca. [validation] es null mientras no se haya contrastado nada.
 */
class DecodedDailyBandSource(
    private val reader: BandDailyReader,
    private val validation: DailyValidation? = null,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : BandHealthSource {
    override val id = "band10"

    override suspend fun fetch(since: Instant?): BandHealthFetch {
        val valid = validation?.takeIf { it.anyEnabled }
            ?: return BandHealthFetch.Pending(BandHealthPending.DECODER_MISSING)
        val data = when (val read = reader.read(since)) {
            is DailyRead.Pending -> return BandHealthFetch.Pending(read.reason)
            is DailyRead.Ready -> read.data
        }
        if (!data.origin.authenticatedSession) return BandHealthFetch.Pending(BandHealthPending.NOT_AUTHORIZED)
        // La validación vale para un firmware: con otro, o sin saber cuál, no hay nada validado.
        if (data.origin.firmware != valid.firmware) return BandHealthFetch.Pending(BandHealthPending.DECODER_MISSING)
        return BandHealthFetch.Received(BandDailyBridge.toBatch(data, valid, since, zone()))
    }
}
