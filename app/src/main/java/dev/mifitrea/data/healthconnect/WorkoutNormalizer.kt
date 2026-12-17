package dev.mifitrea.data.healthconnect

import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.FragmentKind
import dev.mifitrea.domain.Lap
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import java.time.Instant
import java.time.ZoneId

/** Versión de un registro en su origen. Mayor = más reciente. */
data class SourceVersion(val lastModified: Instant, val clientVersion: Long) : Comparable<SourceVersion> {
    override fun compareTo(other: SourceVersion): Int =
        compareValuesBy(this, other, { it.lastModified }, { it.clientVersion })
}

enum class NoteKind {
    /** La métrica no se ha leído por falta de permiso. Queda ausente, no a cero. */
    METRIC_NOT_GRANTED,
    /** Algún registro cruza el límite de la sesión: no se reparte, la métrica queda ausente. */
    RECORDS_OUTSIDE_SESSION,
    /** Registros del mismo origen solapados: sumarlos contaría dos veces. Métrica ausente. */
    OVERLAPPING_RECORDS,
    /** Valores distintos en el mismo instante: se descartan esos instantes. */
    CONFLICTING_SAMPLES,
    /** Pausas fuera de la sesión o con intervalo inválido: pausas desconocidas. */
    PAUSES_INVALID,
    LAPS_OUTSIDE_SESSION,
    /** Hay ruta en origen pero el usuario no ha activado la importación de rutas. */
    ROUTE_OMITTED,
    ROUTE_NOT_GRANTED,
    /** El consentimiento por sesión se ha denegado: sesión parcial. */
    ROUTE_CONSENT_DENIED,
    ROUTE_POINTS_DISCARDED,
    /** El origen no declara desplazamiento horario: se usa la zona por defecto. */
    ZONE_ASSUMED,
    /** Tipo sin equivalente: Sport.OTHER y se conserva el código original. */
    SPORT_UNMAPPED,
    /** Caminata clasificada como exterior porque el origen tiene ruta. */
    SPORT_FROM_ROUTE,
    /** Energía activa mayor que la total: se descartan ambas. */
    ENERGY_INCONSISTENT,
}

data class ImportNote(val kind: NoteKind, val metric: HcMetric? = null)

/**
 * Sesión importada y normalizada al dominio, con la trazabilidad que el dominio aún no modela.
 * [reportedDevice] se copia tal cual del origen. Nunca se deduce el modelo de pulsera.
 */
data class ImportedWorkout(
    val session: WorkoutSession,
    val version: SourceVersion,
    val origin: String,
    val rawExerciseType: Int,
    val reportedDevice: HcDevice?,
    val notes: Set<ImportNote>,
) {
    val key: SessionKey get() = session.key
}

data class Rejection(val healthConnectId: String, val reason: String)

/** Decisión ya tomada sobre la ruta de una sesión antes de normalizar. */
sealed interface RouteResolution {
    /** El origen no tiene ruta. */
    data object Absent : RouteResolution
    data object Omitted : RouteResolution
    data object NotGranted : RouteResolution
    data object Denied : RouteResolution
    data class Loaded(val points: List<HcRoutePoint>) : RouteResolution
}

sealed interface NormalizeResult {
    data class Ok(val workout: ImportedWorkout) : NormalizeResult
    data class Rejected(val rejection: Rejection) : NormalizeResult
}

/** Conversión pura de una sesión de Health Connect y sus registros asociados al modelo de dominio. */
object WorkoutNormalizer {
    const val SOURCE_PREFIX = "hc:"
    const val INTERMEDIARY = "Health Connect"

    /** Una fuente por app de origen: los datos de dos apps nunca comparten clave. */
    fun sourceFor(origin: String) = Source(id = SOURCE_PREFIX + origin, provenance = Provenance.IMPORTED, intermediary = INTERMEDIARY)

    fun normalize(
        s: HcExerciseSession,
        associated: HcAssociatedRecords,
        granted: Set<HcPermission>,
        route: RouteResolution,
        defaultZone: ZoneId,
    ): NormalizeResult {
        val id = s.metadata.id
        if (!s.end.isAfter(s.start)) return reject(id, "intervalo vacío o invertido")
        val origin = s.metadata.dataOrigin
        val interval = TimeInterval(s.start, s.end)
        val notes = mutableSetOf<ImportNote>()
        fun inside(t: Instant) = !t.isBefore(s.start) && !t.isAfter(s.end)

        val zone: ZoneId = s.startZoneOffset ?: defaultZone.also { notes += ImportNote(NoteKind.ZONE_ASSUMED) }

        val pauses = pausesOf(s, ::inside, notes)

        val (validLaps, badLaps) = s.laps.partition { it.end.isAfter(it.start) && inside(it.start) && inside(it.end) }
        if (badLaps.isNotEmpty()) notes += ImportNote(NoteKind.LAPS_OUTSIDE_SESSION)
        val laps = validLaps.sortedBy { it.start }.mapIndexed { i, l ->
            Lap(index = i + 1, interval = TimeInterval(l.start, l.end), distanceM = l.lengthM)
        }

        fun total(m: HcMetric): Double? = intervalTotal(m, associated, origin, interval, granted, notes)
        val distance = total(HcMetric.DISTANCE)
        val steps = total(HcMetric.STEPS)?.let { Math.round(it) }
        var active = total(HcMetric.ACTIVE_ENERGY)
        var totalKcal = total(HcMetric.TOTAL_ENERGY)
        if (active != null && totalKcal != null && active > totalKcal) {
            notes += ImportNote(NoteKind.ENERGY_INCONSISTENT)
            active = null; totalKcal = null
        }

        val samples = listOfNotNull(
            seriesOf(HcMetric.HEART_RATE, SampleType.HEART_RATE, associated, origin, granted, ::inside, notes),
            seriesOf(HcMetric.SPEED, SampleType.SPEED, associated, origin, granted, ::inside, notes),
        )

        val domainRoute = routeOf(route, ::inside, notes)

        val sport = sportOf(s, notes)

        val received = buildSet {
            add(FragmentKind.SUMMARY)
            if (samples.isNotEmpty()) add(FragmentKind.SAMPLES)
            if (domainRoute != null) add(FragmentKind.ROUTE)
        }
        val expected = buildSet {
            add(FragmentKind.SUMMARY)
            if (route is RouteResolution.Denied || route is RouteResolution.Loaded) add(FragmentKind.ROUTE)
        }

        val source = sourceFor(origin)
        return try {
            val session = WorkoutSession(
                key = SessionKey(source.id, id),
                source = source,
                sport = sport,
                interval = interval,
                zone = zone,
                pauses = pauses,
                totals = Totals(distanceM = distance, steps = steps, energy = Energy(active, totalKcal)),
                laps = laps,
                samples = samples,
                route = domainRoute,
                received = received,
                expected = expected,
            )
            NormalizeResult.Ok(
                ImportedWorkout(
                    session = session,
                    version = SourceVersion(s.metadata.lastModified, s.metadata.clientRecordVersion),
                    origin = origin,
                    rawExerciseType = s.exerciseType,
                    reportedDevice = s.metadata.device,
                    notes = notes,
                ),
            )
        } catch (e: IllegalArgumentException) {
            reject(id, e.message ?: "sesión no válida")
        }
    }

    private fun reject(id: String, reason: String) = NormalizeResult.Rejected(Rejection(id, reason))

    /** Sólo los segmentos PAUSE descuentan tiempo. Sin segmentos de pausa, las pausas son desconocidas. */
    private fun pausesOf(s: HcExerciseSession, inside: (Instant) -> Boolean, notes: MutableSet<ImportNote>): Pauses {
        val raw = s.segments.filter { it.kind == HcSegmentKind.PAUSE }
        if (raw.isEmpty()) return Pauses.Unknown
        if (raw.any { !it.end.isAfter(it.start) || !inside(it.start) || !inside(it.end) }) {
            notes += ImportNote(NoteKind.PAUSES_INVALID)
            return Pauses.Unknown
        }
        // Une pausas solapadas del origen para no descontar dos veces el mismo tiempo.
        val merged = mutableListOf<TimeInterval>()
        for (p in raw.sortedBy { it.start }) {
            val last = merged.lastOrNull()
            if (last != null && !p.start.isAfter(last.end)) {
                merged[merged.lastIndex] = TimeInterval(last.start, maxOf(last.end, p.end))
            } else {
                merged += TimeInterval(p.start, p.end)
            }
        }
        return Pauses.Documented(merged)
    }

    private fun intervalTotal(
        m: HcMetric,
        a: HcAssociatedRecords,
        origin: String,
        session: TimeInterval,
        granted: Set<HcPermission>,
        notes: MutableSet<ImportNote>,
    ): Double? {
        if (m.permission !in granted) {
            notes += ImportNote(NoteKind.METRIC_NOT_GRANTED, m)
            return null
        }
        val touching = a.intervals[m].orEmpty()
            .filter { it.metadata.dataOrigin == origin && it.end.isAfter(session.start) && it.start.isBefore(session.end) }
        if (touching.isEmpty()) return null
        if (touching.any { it.start.isBefore(session.start) || it.end.isAfter(session.end) || it.end.isBefore(it.start) }) {
            notes += ImportNote(NoteKind.RECORDS_OUTSIDE_SESSION, m)
            return null
        }
        val sorted = touching.distinctBy { it.metadata.id }.sortedBy { it.start }
        if (sorted.zipWithNext().any { (x, y) -> y.start.isBefore(x.end) }) {
            notes += ImportNote(NoteKind.OVERLAPPING_RECORDS, m)
            return null
        }
        return sorted.sumOf { it.value }
    }

    private fun seriesOf(
        m: HcMetric,
        type: SampleType,
        a: HcAssociatedRecords,
        origin: String,
        granted: Set<HcPermission>,
        inside: (Instant) -> Boolean,
        notes: MutableSet<ImportNote>,
    ): SampleSeries? {
        if (m.permission !in granted) {
            notes += ImportNote(NoteKind.METRIC_NOT_GRANTED, m)
            return null
        }
        val byTime = a.series[m].orEmpty()
            .filter { it.metadata.dataOrigin == origin }
            .distinctBy { it.metadata.id }
            .flatMap { it.samples }
            .filter { inside(it.time) }
            .groupBy { it.time }
        val points = byTime.entries.mapNotNull { (t, xs) ->
            if (xs.map { it.value }.distinct().size == 1) Sample(t, xs.first().value) else {
                notes += ImportNote(NoteKind.CONFLICTING_SAMPLES, m)
                null
            }
        }.sortedBy { it.time }
        return if (points.isEmpty()) null else SampleSeries(type, nominalPeriod = null, points = points)
    }

    private fun routeOf(r: RouteResolution, inside: (Instant) -> Boolean, notes: MutableSet<ImportNote>): Route? = when (r) {
        RouteResolution.Absent -> null
        RouteResolution.Omitted -> null.also { notes += ImportNote(NoteKind.ROUTE_OMITTED) }
        RouteResolution.NotGranted -> null.also { notes += ImportNote(NoteKind.ROUTE_NOT_GRANTED) }
        RouteResolution.Denied -> null.also { notes += ImportNote(NoteKind.ROUTE_CONSENT_DENIED) }
        is RouteResolution.Loaded -> {
            val ok = r.points.filter { inside(it.time) && it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
            if (ok.size != r.points.size) notes += ImportNote(NoteKind.ROUTE_POINTS_DISCARDED)
            if (ok.isEmpty()) null else Route(
                RouteOrigin.IMPORTED,
                ok.sortedBy { it.time }.map { RoutePoint(it.time, it.lat, it.lon, it.altitudeM, it.horizontalAccuracyM) },
            )
        }
    }

    private fun sportOf(s: HcExerciseSession, notes: MutableSet<ImportNote>): Sport = when (s.exerciseType) {
        HcExerciseTypes.RUNNING -> Sport.OUTDOOR_RUN
        HcExerciseTypes.RUNNING_TREADMILL -> Sport.INDOOR_RUN
        HcExerciseTypes.BIKING -> Sport.OUTDOOR_CYCLING
        HcExerciseTypes.BIKING_STATIONARY -> Sport.INDOOR_CYCLING
        HcExerciseTypes.WALKING ->
            // Health Connect no distingue caminata interior y exterior. Sólo una ruta en origen lo decide.
            if (s.route != HcRouteResult.NoData) Sport.OUTDOOR_WALK.also { notes += ImportNote(NoteKind.SPORT_FROM_ROUTE) }
            else Sport.OTHER.also { notes += ImportNote(NoteKind.SPORT_UNMAPPED) }
        else -> Sport.OTHER.also { notes += ImportNote(NoteKind.SPORT_UNMAPPED) }
    }
}
