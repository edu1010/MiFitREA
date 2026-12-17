package dev.mifitrea.data.local

import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.FragmentKind
import dev.mifitrea.domain.Lap
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncState
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Filas de una sesión lista para escribir. [session].seq lo asigna la transacción. */
internal class SessionRows(
    val session: SessionEntity,
    val pauses: List<PauseEntity>,
    val laps: List<LapEntity>,
    val series: List<SeriesEntity>,
    val sampleChunks: List<SampleChunkEntity>,
    val routeChunks: List<RouteChunkEntity>,
)

/** Contenido completo de una StoreTransaction ya convertido a filas. */
internal class CommitRows(
    val sessions: List<SessionRows>,
    /** Claves cuyos pendientes se sustituyen; lista vacía = borrar. */
    val pending: List<Pair<SessionKey, List<PendingChunkEntity>>>,
    val state: SyncStateEntity?,
)

/** Filas leídas de una sesión, en el orden de sus columnas de posición. */
internal class LoadedSession(
    val session: SessionEntity,
    val pauses: List<PauseEntity>,
    val laps: List<LapEntity>,
    val series: List<SeriesEntity>,
    val sampleChunks: List<SampleChunkEntity>,
    val routeChunks: List<RouteChunkEntity>,
)

internal object Mapping {

    // ---------- dominio → filas ----------

    fun toRows(s: WorkoutSession): SessionRows {
        val src = s.key.sourceId; val ext = s.key.externalId
        val t = s.totals
        val session = SessionEntity(
            sourceId = src, externalId = ext, seq = 0,
            provenance = s.source.provenance.name, intermediary = s.source.intermediary,
            sport = s.sport.name,
            startEpochS = s.interval.start.epochSecond, startNano = s.interval.start.nano,
            endEpochS = s.interval.end.epochSecond, endNano = s.interval.end.nano,
            zoneId = s.zone.id,
            pausesDocumented = s.pauses is Pauses.Documented,
            distanceM = t.distanceM, steps = t.steps,
            activeKcal = t.energy.activeKcal, totalKcal = t.energy.totalKcal,
            avgHeartRate = t.avgHeartRate, maxHeartRate = t.maxHeartRate,
            activeDurationS = t.activeDuration?.seconds, activeDurationNano = t.activeDuration?.nano,
            routeOrigin = s.route?.origin?.name,
            received = kinds(s.received), expected = kinds(s.expected),
            dupSourceId = s.duplicateOf?.sourceId, dupExternalId = s.duplicateOf?.externalId,
        )
        val pauses = (s.pauses as? Pauses.Documented)?.intervals.orEmpty().mapIndexed { i, p ->
            PauseEntity(src, ext, i, p.start.epochSecond, p.start.nano, p.end.epochSecond, p.end.nano)
        }
        val laps = s.laps.mapIndexed { i, l ->
            LapEntity(
                src, ext, i, l.index,
                l.interval.start.epochSecond, l.interval.start.nano, l.interval.end.epochSecond, l.interval.end.nano,
                l.distanceM, l.energy.activeKcal, l.energy.totalKcal, l.avgHeartRate,
            )
        }
        val series = s.samples.mapIndexed { i, ser ->
            SeriesEntity(src, ext, ser.type.name, i, ser.nominalPeriod?.seconds, ser.nominalPeriod?.nano, ser.points.size)
        }
        val sampleChunks = s.samples.flatMap { ser ->
            BinaryCodec.encodeSamples(ser.points).mapIndexed { c, (n, data) -> SampleChunkEntity(src, ext, ser.type.name, c, n, data) }
        }
        val routeChunks = s.route?.let { r ->
            BinaryCodec.encodeRoute(r.points).mapIndexed { c, (n, data) -> RouteChunkEntity(src, ext, c, n, data) }
        }.orEmpty()
        return SessionRows(session, pauses, laps, series, sampleChunks, routeChunks)
    }

    fun pendingRows(key: SessionKey, fragments: List<SessionFragment>): List<PendingChunkEntity> =
        fragments.flatMapIndexed { pos, f ->
            require(f.key == key) { "fragmento pendiente con otra clave" }
            BinaryCodec.split(BinaryCodec.encodeFragment(f)).mapIndexed { c, part ->
                PendingChunkEntity(key.sourceId, key.externalId, pos, c, f.kind.name, part)
            }
        }

    fun toEntity(st: SyncState) = SyncStateEntity(
        sourceId = st.sourceId,
        confirmedCursor = st.confirmedCursor,
        lastCompletedS = st.lastCompletedAt?.epochSecond, lastCompletedNano = st.lastCompletedAt?.nano,
        lastAttemptS = st.lastAttemptAt?.epochSecond, lastAttemptNano = st.lastAttemptAt?.nano,
        lastError = st.lastError?.name,
        unacknowledgedCursor = st.unacknowledgedCursor,
    )

    // ---------- filas → dominio ----------

    fun toDomain(l: LoadedSession): WorkoutSession {
        val e = l.session
        val key = SessionKey(e.sourceId, e.externalId)
        val pauses = if (e.pausesDocumented) {
            Pauses.Documented(l.pauses.sortedBy { it.position }.map {
                TimeInterval(instant(it.startEpochS, it.startNano), instant(it.endEpochS, it.endNano))
            })
        } else {
            check(l.pauses.isEmpty()) { "pausas guardadas en una sesión con pausas desconocidas" }
            Pauses.Unknown
        }
        val laps = l.laps.sortedBy { it.position }.map {
            Lap(
                index = it.lapIndex,
                interval = TimeInterval(instant(it.startEpochS, it.startNano), instant(it.endEpochS, it.endNano)),
                distanceM = it.distanceM,
                energy = Energy(it.activeKcal, it.totalKcal),
                avgHeartRate = it.avgHeartRate,
            )
        }
        val chunksByType = l.sampleChunks.groupBy { it.type }
        val samples = l.series.sortedBy { it.position }.map { ser ->
            val chunks = chunksByType[ser.type].orEmpty().sortedBy { it.chunk }
            checkChunks(chunks.map { it.chunk })
            val points = BinaryCodec.decodeSamples(chunks.map { it.pointCount to it.data })
            check(points.size == ser.pointCount) { "serie incompleta" }
            SampleSeries(SampleType.valueOf(ser.type), duration(ser.nominalPeriodS, ser.nominalPeriodNano), points)
        }
        val route = e.routeOrigin?.let { origin ->
            val chunks = l.routeChunks.sortedBy { it.chunk }
            checkChunks(chunks.map { it.chunk })
            Route(RouteOrigin.valueOf(origin), BinaryCodec.decodeRoute(chunks.map { it.pointCount to it.data }))
        }
        check(route != null || l.routeChunks.isEmpty()) { "puntos de ruta sin ruta" }
        val dup = if (e.dupSourceId != null && e.dupExternalId != null) SessionKey(e.dupSourceId, e.dupExternalId) else null
        return WorkoutSession(
            key = key,
            source = Source(e.sourceId, Provenance.valueOf(e.provenance), e.intermediary),
            sport = Sport.valueOf(e.sport),
            interval = TimeInterval(instant(e.startEpochS, e.startNano), instant(e.endEpochS, e.endNano)),
            zone = ZoneId.of(e.zoneId),
            pauses = pauses,
            totals = Totals(
                distanceM = e.distanceM, steps = e.steps,
                energy = Energy(e.activeKcal, e.totalKcal),
                avgHeartRate = e.avgHeartRate, maxHeartRate = e.maxHeartRate,
                activeDuration = duration(e.activeDurationS, e.activeDurationNano),
            ),
            laps = laps,
            samples = samples,
            route = route,
            received = parseKinds(e.received),
            expected = parseKinds(e.expected),
            duplicateOf = dup,
        )
    }

    fun pendingFromRows(rows: List<PendingChunkEntity>): List<SessionFragment> =
        rows.groupBy { it.position }.toSortedMap().values.map { parts ->
            val sorted = parts.sortedBy { it.chunk }
            checkChunks(sorted.map { it.chunk })
            BinaryCodec.decodeFragment(BinaryCodec.join(sorted.map { it.data }))
        }

    fun toDomain(e: SyncStateEntity) = SyncState(
        sourceId = e.sourceId,
        confirmedCursor = e.confirmedCursor,
        lastCompletedAt = e.lastCompletedS?.let { instant(it, e.lastCompletedNano ?: 0) },
        lastAttemptAt = e.lastAttemptS?.let { instant(it, e.lastAttemptNano ?: 0) },
        lastError = e.lastError?.let { SyncError.valueOf(it) },
        unacknowledgedCursor = e.unacknowledgedCursor,
    )

    // ---------- auxiliares ----------

    private fun instant(s: Long, n: Int): Instant = Instant.ofEpochSecond(s, n.toLong())
    private fun duration(s: Long?, n: Int?): Duration? = s?.let { Duration.ofSeconds(it, (n ?: 0).toLong()) }

    private fun kinds(k: Set<FragmentKind>) = k.sortedBy { it.ordinal }.joinToString(",") { it.name }
    private fun parseKinds(text: String): Set<FragmentKind> =
        text.split(',').filter { it.isNotBlank() }.map { FragmentKind.valueOf(it) }.toSet()

    /** Los trozos deben ser 0..n-1 sin huecos: un trozo perdido es corrupción, no una serie más corta. */
    private fun checkChunks(numbers: List<Int>) = check(numbers == numbers.indices.toList()) { "trozos no consecutivos" }
}
