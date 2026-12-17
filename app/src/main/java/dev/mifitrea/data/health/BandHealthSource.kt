package dev.mifitrea.data.health

import dev.mifitrea.ui.health.DayActivity
import dev.mifitrea.ui.health.HealthDemo
import dev.mifitrea.ui.health.HealthOrigin
import dev.mifitrea.ui.health.SleepNight
import dev.mifitrea.ui.health.TimedValue
import dev.mifitrea.ui.health.VitalityDay
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/*
 * Entrada de las series de salud de la pulsera. Cuando se sepa decodificar el canal de la Band 10 basta con
 * implementar [BandHealthSource]; HealthRepository guarda, deduplica y publica lo recibido. Los tipos de las
 * series son los de ui.health (HealthData) para que la pantalla no necesite conversiones.
 * Ausencia = null o lista vacía, nunca 0.
 */

/** Series de salud que el modelo distingue. Unidades: lpm, porcentaje 0..100, puntos 0..100. */
enum class HealthMetric { HEART_RATE, SPO2, STRESS }

/**
 * Procedencia de un lote. [device] es una referencia local (nunca MAC ni número de serie). [firmware] solo si
 * el dispositivo la ha comunicado. [receivedAt] es el momento de recepción en el teléfono.
 */
data class HealthProvenance(val device: String?, val firmware: String?, val receivedAt: Instant)

/**
 * Lo que una fuente ha entregado. [until] es el avance que se guardará para la próxima petición, y solo tras
 * persistir el lote. Valores imposibles se rechazan aquí: un pulso de 0 lpm es ausencia, no un dato.
 */
data class BandHealthBatch(
    val origin: HealthOrigin,
    val provenance: HealthProvenance,
    val until: Instant,
    val activity: List<DayActivity> = emptyList(),
    val sleep: List<SleepNight> = emptyList(),
    val heartRate: List<TimedValue> = emptyList(),
    val spo2: List<TimedValue> = emptyList(),
    val stress: List<TimedValue> = emptyList(),
    val vitality: List<VitalityDay> = emptyList(),
) {
    init {
        heartRate.forEach { require(it.value.isFinite() && it.value > 0) { "pulso fuera de rango" } }
        spo2.forEach { require(it.value.isFinite() && it.value > 0 && it.value <= 100) { "SpO2 fuera de rango" } }
        stress.forEach { require(it.value.isFinite() && it.value in 0.0..100.0) { "estrés fuera de rango" } }
        activity.forEach { a -> a.activeKcal?.let { require(it.isFinite()) } }
        requireUnique(activity.map { it.day }, "actividad")
        requireUnique(vitality.map { it.day }, "vitalidad")
        requireUnique(sleep.map { it.inBedStart }, "sueño")
        requireUnique(heartRate.map { it.time }, "pulso")
        requireUnique(spo2.map { it.time }, "SpO2")
        requireUnique(stress.map { it.time }, "estrés")
    }

    fun samples(metric: HealthMetric): List<TimedValue> = when (metric) {
        HealthMetric.HEART_RATE -> heartRate
        HealthMetric.SPO2 -> spo2
        HealthMetric.STRESS -> stress
    }

    private fun <T> requireUnique(keys: List<T>, what: String) =
        require(keys.size == keys.toSet().size) { "clave repetida en $what" }
}

/** Por qué una fuente no entrega datos. No equivale a «sin datos» ni a éxito. */
enum class BandHealthPending {
    /** El formato de las series de la pulsera aún no se sabe decodificar. */
    DECODER_MISSING,
    /** No hay enlace con la pulsera. */
    NO_LINK,
    /** Falta una sesión autorizada con la pulsera. */
    NOT_AUTHORIZED,
}

sealed interface BandHealthFetch {
    data class Received(val batch: BandHealthBatch) : BandHealthFetch
    data class Pending(val reason: BandHealthPending) : BandHealthFetch
}

/**
 * Fuente de series de salud. [id] identifica el avance guardado; debe ser estable entre versiones.
 * [since] es el `until` del último lote persistido de esta fuente, o null la primera vez. Una fuente puede
 * devolver datos anteriores a [since]: el repositorio deduplica.
 */
interface BandHealthSource {
    val id: String
    suspend fun fetch(since: Instant?): BandHealthFetch
}

/** Fuente real mientras no exista decodificador: responde siempre pendiente, nunca un lote vacío. */
class UnavailableBandHealthSource(
    private val reason: BandHealthPending = BandHealthPending.DECODER_MISSING,
) : BandHealthSource {
    override val id = "band10"
    override suspend fun fetch(since: Instant?): BandHealthFetch = BandHealthFetch.Pending(reason)
}

/**
 * Series inventadas (HealthDemo) marcadas DEMO. Mismo día → mismo lote, así que repetir no duplica.
 * No proceden de ningún registro.
 */
class DemoBandHealthSource(private val clock: Clock = Clock.systemDefaultZone()) : BandHealthSource {
    override val id = "demo"

    override suspend fun fetch(since: Instant?): BandHealthFetch {
        val now = clock.instant()
        val demo = HealthDemo.data(LocalDate.now(clock), clock.zone)
        return BandHealthFetch.Received(
            BandHealthBatch(
                HealthOrigin.DEMO, HealthProvenance(DEMO_DEVICE, null, now), now,
                demo.activity, demo.sleep, demo.heartRate, demo.spo2, demo.stress, demo.vitality,
            ),
        )
    }

    companion object { const val DEMO_DEVICE = "DEMO" }
}
