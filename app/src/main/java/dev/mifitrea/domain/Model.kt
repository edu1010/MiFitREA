package dev.mifitrea.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/*
 * Modelo de entrenamiento independiente de Android.
 *
 * Unidades internas: segundos (Duration), metros, pasos, kcal y pulsaciones por minuto.
 * Una métrica ausente es null; nunca se sustituye por 0.
 * Los instantes son UTC (Instant); la zona observada se guarda aparte para mostrar y agrupar.
 */

/** Cómo llegó el registro a la app. */
enum class Provenance { DIRECT, IMPORTED, DEMO }

/**
 * Fuente concreta. [id] identifica el adaptador ("band10-ble", "import-file", "demo").
 * [intermediary] nombra el intermediario de una importación (archivo, Health Connect…).
 */
data class Source(
    val id: String,
    val provenance: Provenance,
    val intermediary: String? = null,
) {
    init {
        require(id.isNotBlank()) { "source id vacío" }
        require(provenance == Provenance.IMPORTED || intermediary == null) {
            "solo una importación declara intermediario"
        }
    }
}

/** Identidad estable de una sesión: una sola sesión por fuente e identificador externo. */
data class SessionKey(val sourceId: String, val externalId: String) {
    init {
        require(sourceId.isNotBlank() && externalId.isNotBlank()) { "clave incompleta" }
    }
}

/** Intervalo semiabierto [start, end). */
data class TimeInterval(val start: Instant, val end: Instant) {
    init { require(!end.isBefore(start)) { "fin anterior al inicio" } }
    val duration: Duration get() = Duration.between(start, end)
    fun overlaps(o: TimeInterval) = start < o.end && o.start < end
    fun overlap(o: TimeInterval): Duration {
        val s = maxOf(start, o.start); val e = minOf(end, o.end)
        return if (e > s) Duration.between(s, e) else Duration.ZERO
    }
    operator fun contains(t: Instant) = !t.isBefore(start) && t.isBefore(end)
}

enum class Sport { INDOOR_WALK, INDOOR_RUN, INDOOR_CYCLING, OUTDOOR_WALK, OUTDOOR_RUN, OUTDOOR_CYCLING, FREE_TRAINING, OTHER }

/** Pausas: documentadas (posiblemente vacías) o desconocidas. Desconocidas impiden calcular el tiempo activo. */
sealed interface Pauses {
    data object Unknown : Pauses
    data class Documented(val intervals: List<TimeInterval>) : Pauses
}

/** Energía en kcal. Activa ≤ total cuando ambas existen. Ninguna se deduce de la otra. */
data class Energy(val activeKcal: Double? = null, val totalKcal: Double? = null) {
    init {
        activeKcal?.let { require(it >= 0) }
        totalKcal?.let { require(it >= 0) }
        if (activeKcal != null && totalKcal != null) require(activeKcal <= totalKcal) { "activa > total" }
    }
}

/** Totales que entrega el resumen del proveedor. Son autoritativos: no se recalculan sumando muestras. */
data class Totals(
    val distanceM: Double? = null,
    val steps: Long? = null,
    val energy: Energy = Energy(),
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    /** Tiempo activo si el proveedor lo declara; prevalece sobre el cálculo con pausas. */
    val activeDuration: Duration? = null,
) {
    init {
        distanceM?.let { require(it >= 0) }
        steps?.let { require(it >= 0) }
        activeDuration?.let { require(!it.isNegative) }
    }
}

data class Lap(
    val index: Int,
    val interval: TimeInterval,
    val distanceM: Double? = null,
    val energy: Energy = Energy(),
    val avgHeartRate: Int? = null,
)

enum class SampleType(val unit: String) { HEART_RATE("bpm"), CADENCE("spm"), SPEED("m/s"), STEPS_INTERVAL("steps"), ALTITUDE("m") }

data class Sample(val time: Instant, val value: Double)

/**
 * Serie de muestras ordenada y sin instantes repetidos.
 * [nominalPeriod] permite detectar huecos: dos muestras separadas más de 2 periodos delimitan un hueco.
 * Los huecos se muestran como tales; no se interpolan.
 */
data class SampleSeries(val type: SampleType, val nominalPeriod: Duration?, val points: List<Sample>) {
    init {
        require(points.zipWithNext().all { (a, b) -> a.time < b.time }) { "muestras desordenadas o repetidas" }
        nominalPeriod?.let { require(!it.isZero && !it.isNegative) }
    }

    fun gaps(): List<TimeInterval> {
        val p = nominalPeriod ?: return emptyList()
        val limit = p.multipliedBy(2)
        return points.zipWithNext()
            .filter { (a, b) -> Duration.between(a.time, b.time) > limit }
            .map { (a, b) -> TimeInterval(a.time, b.time) }
    }
}

enum class RouteOrigin { PHONE_GPS, DEVICE, IMPORTED }

data class RoutePoint(val time: Instant, val lat: Double, val lon: Double, val altitudeM: Double? = null, val accuracyM: Double? = null) {
    init { require(lat in -90.0..90.0 && lon in -180.0..180.0) { "coordenada fuera de rango" } }
}

/** Ruta registrada. Una sesión sin ruta tiene route = null; nunca se fabrica a partir de la distancia. */
data class Route(val origin: RouteOrigin, val points: List<RoutePoint>) {
    init {
        require(points.isNotEmpty()) { "ruta vacía: usar null" }
        require(points.zipWithNext().all { (a, b) -> !b.time.isBefore(a.time) }) { "ruta desordenada" }
    }
}

enum class FragmentKind { SUMMARY, SAMPLES, ROUTE }

enum class Completeness { PARTIAL, COMPLETE }

/**
 * Sesión de entrenamiento normalizada.
 *
 * Invariantes:
 *  - una única sesión por [key]; [source].id == key.sourceId;
 *  - pausas, vueltas, muestras y ruta quedan dentro de [interval];
 *  - las pausas no se solapan entre sí;
 *  - [duplicateOf] apunta a la sesión preferida de otra fuente: ésta se conserva para trazabilidad
 *    pero no cuenta en totales ni listados de Salud.
 */
data class WorkoutSession(
    val key: SessionKey,
    val source: Source,
    val sport: Sport,
    val interval: TimeInterval,
    /** Zona u offset observado al registrar (ZoneId.of("Europe/Madrid") o ZoneOffset). */
    val zone: ZoneId,
    val pauses: Pauses = Pauses.Unknown,
    val totals: Totals = Totals(),
    val laps: List<Lap> = emptyList(),
    val samples: List<SampleSeries> = emptyList(),
    val route: Route? = null,
    val received: Set<FragmentKind> = setOf(FragmentKind.SUMMARY),
    val expected: Set<FragmentKind> = setOf(FragmentKind.SUMMARY),
    val duplicateOf: SessionKey? = null,
) {
    init {
        require(source.id == key.sourceId) { "fuente y clave no coinciden" }
        require(duplicateOf != key) { "una sesión no puede duplicarse a sí misma" }
        val inside = { t: Instant -> !t.isBefore(interval.start) && !t.isAfter(interval.end) }
        (pauses as? Pauses.Documented)?.intervals?.let { ps ->
            require(ps.all { inside(it.start) && inside(it.end) }) { "pausa fuera de la sesión" }
            require(ps.sortedBy { it.start }.zipWithNext().none { (a, b) -> a.overlaps(b) }) { "pausas solapadas" }
        }
        require(laps.all { inside(it.interval.start) && inside(it.interval.end) }) { "vuelta fuera de la sesión" }
        require(samples.all { s -> s.points.all { inside(it.time) } }) { "muestra fuera de la sesión" }
        require(route?.points?.all { inside(it.time) } ?: true) { "punto de ruta fuera de la sesión" }
        require(samples.map { it.type }.toSet().size == samples.size) { "serie repetida" }
    }

    val elapsed: Duration get() = interval.duration

    /** Tiempo activo: el declarado, o el transcurrido menos pausas documentadas; null si no se puede saber. */
    val activeDuration: Duration?
        get() = totals.activeDuration ?: when (val p = pauses) {
            Pauses.Unknown -> null
            is Pauses.Documented -> elapsed - p.intervals.fold(Duration.ZERO) { acc, i -> acc + i.duration }
        }

    val completeness: Completeness get() = if (received.containsAll(expected)) Completeness.COMPLETE else Completeness.PARTIAL

    val isCanonical: Boolean get() = duplicateOf == null

    fun localStart(): ZonedDateTime = interval.start.atZone(zone)
    fun localEnd(): ZonedDateTime = interval.end.atZone(zone)

    /** Día local de la ficha: el del inicio en la zona observada. Una sesión que cruza medianoche tiene una única ficha. */
    fun localDay(): LocalDate = localStart().toLocalDate()

    fun series(type: SampleType): SampleSeries? = samples.firstOrNull { it.type == type }
}

/**
 * Agrupa sesiones canónicas por día local. Criterio: día del inicio en la zona observada de cada sesión
 * ([displayZone] = null) o en una zona elegida al viajar. Las duplicadas de otra fuente no se cuentan.
 */
fun List<WorkoutSession>.byLocalDay(displayZone: ZoneId? = null): Map<LocalDate, List<WorkoutSession>> =
    filter { it.isCanonical }
        .sortedBy { it.interval.start }
        .groupBy { s -> displayZone?.let { s.interval.start.atZone(it).toLocalDate() } ?: s.localDay() }
