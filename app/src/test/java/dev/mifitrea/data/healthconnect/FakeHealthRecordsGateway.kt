package dev.mifitrea.data.healthconnect

import dev.mifitrea.domain.TimeInterval
import kotlinx.coroutines.CompletableDeferred
import java.time.Instant
import java.time.ZoneOffset

/** Origen ficticio con el nombre de paquete de Mi Fitness. Todos los valores son inventados. */
const val MI_FITNESS = "com.xiaomi.wearable"
const val OTHER_APP = "org.example.otherapp"

val T0: Instant = Instant.parse("2026-01-10T09:00:00Z")
fun at(minutes: Long): Instant = T0.plusSeconds(minutes * 60)
val PLUS_ONE: ZoneOffset = ZoneOffset.ofHours(1)

fun meta(id: String, origin: String = MI_FITNESS, modified: Instant = T0, version: Long = 0, device: HcDevice? = null) =
    HcMetadata(id = id, dataOrigin = origin, lastModified = modified, clientRecordVersion = version, device = device)

fun session(
    id: String,
    type: Int = HcExerciseTypes.RUNNING_TREADMILL,
    start: Instant = at(0),
    end: Instant = at(20),
    origin: String = MI_FITNESS,
    modified: Instant = T0,
    offset: ZoneOffset? = PLUS_ONE,
    segments: List<HcSegment> = emptyList(),
    laps: List<HcLap> = emptyList(),
    route: HcRouteResult = HcRouteResult.NoData,
    device: HcDevice? = null,
) = HcExerciseSession(meta(id, origin, modified, device = device), type, start, end, offset, offset, segments, laps, route)

fun interval(id: String, from: Instant, to: Instant, value: Double, origin: String = MI_FITNESS) =
    HcIntervalRecord(meta(id, origin), from, to, value)

val ALL_PERMISSIONS = HcPermission.entries.toSet()

/** Fuente simulada: devuelve páginas fijas y registros asociados sin filtrar por origen, para comprobar el filtro propio. */
class FakeHealthRecordsGateway(
    var granted: Set<HcPermission> = ALL_PERMISSIONS,
    val pages: List<List<HcExerciseSession>> = emptyList(),
    val associated: HcAssociatedRecords = HcAssociatedRecords(),
    val routeAnswers: Map<String, HcRouteResult> = emptyMap(),
) {
    var sessionReads = 0
    var routeRequests = 0
    /** Tras leer esta página (índice), la siguiente lectura falla por revocación. */
    var revokeAfterPage: Int? = null
    /** Al pedir esta página, la llamada queda suspendida hasta cancelarse. */
    var suspendOnPage: Int? = null
    val entered = CompletableDeferred<Unit>()

    val gateway = object : HealthRecordsGateway {
        override suspend fun grantedPermissions() = granted

        override suspend fun readSessions(window: TimeInterval, pageToken: String?): HcPage<HcExerciseSession> {
            val index = pageToken?.toInt() ?: 0
            sessionReads++
            revokeAfterPage?.let { if (index > it) throw HcPermissionRevokedException(setOf(HcPermission.READ_EXERCISE)) }
            if (suspendOnPage == index) {
                entered.complete(Unit)
                CompletableDeferred<Nothing>().await()
            }
            val items = pages.getOrElse(index) { emptyList() }
                .filter { it.end.isAfter(window.start) && it.start.isBefore(window.end) || !it.end.isAfter(it.start) }
            return HcPage(items, if (index + 1 < pages.size) (index + 1).toString() else null)
        }

        override suspend fun readAssociated(interval: TimeInterval, origin: String, metrics: Set<HcMetric>) =
            HcAssociatedRecords(
                intervals = associated.intervals.filterKeys { it in metrics },
                series = associated.series.filterKeys { it in metrics },
            )

        override suspend fun requestRoute(sessionId: String): HcRouteResult {
            routeRequests++
            return routeAnswers[sessionId] ?: HcRouteResult.ConsentRequired
        }
    }
}
