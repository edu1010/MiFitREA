package dev.mifitrea.data.healthconnect

import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord
import android.health.connect.datatypes.DataOrigin
import android.health.connect.datatypes.Device
import android.health.connect.datatypes.DistanceRecord
import android.health.connect.datatypes.ExerciseLap
import android.health.connect.datatypes.ExerciseRoute
import android.health.connect.datatypes.ExerciseSegment
import android.health.connect.datatypes.ExerciseSegmentType
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.Metadata
import android.health.connect.datatypes.Record
import android.health.connect.datatypes.SpeedRecord
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.TotalCaloriesBurnedRecord
import android.health.connect.datatypes.units.Energy
import android.health.connect.datatypes.units.Length
import android.health.connect.datatypes.units.Velocity
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Adaptador de plataforma con objetos reales de android.health.connect (Robolectric, SDK 34) y un
 * cliente falso en lugar de HealthConnectManager. Todos los valores son sintéticos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformHealthRecordsGatewayTest {

    // --- Cliente falso ---

    private class FakeClient : PlatformRecordsClient {
        /** Páginas por tipo de registro. Se devuelven sin filtrar, para probar el filtro propio. */
        val pages = mutableMapOf<Class<*>, List<List<Record>>>()
        val requests = mutableListOf<Pair<Class<*>, ReadRecordsRequestUsingFilters<*>>>()
        var failOn: Pair<Class<*>, Throwable>? = null
        var suspendOn: Class<*>? = null
        var fixedNextToken: Long? = null
        val entered = CompletableDeferred<Unit>()

        override suspend fun <T : Record> read(type: Class<T>, request: ReadRecordsRequestUsingFilters<T>): PlatformPage<T> {
            requests += type to request
            failOn?.let { (t, e) -> if (t == type) throw e }
            if (suspendOn == type) {
                entered.complete(Unit)
                awaitCancellation()
            }
            val all = pages[type].orEmpty()
            val index = request.pageToken.takeIf { it != NO_PAGE_TOKEN }?.toInt() ?: 0
            @Suppress("UNCHECKED_CAST")
            val items = all.getOrElse(index) { emptyList() } as List<T>
            val next = fixedNextToken ?: if (index + 1 < all.size) (index + 1).toLong() else NO_PAGE_TOKEN
            return PlatformPage(items, next)
        }

        fun typesRequested() = requests.map { it.first }
    }

    private class Permissions(var granted: Set<String>) : PermissionChecker {
        override fun isGranted(permission: String) = permission in granted
    }

    private val allPermissions = HcPermission.entries.map(HcPlatformPermissions::nameOf).toSet()
    private val window = TimeInterval(at(-24 * 60), at(24 * 60))
    private val options = ImportOptions(allowedOrigins = setOf(MI_FITNESS), defaultZone = ZoneId.of("Europe/Madrid"))

    private fun gateway(
        client: FakeClient,
        permissions: PermissionChecker = Permissions(allPermissions),
        config: PlatformGatewayConfig = PlatformGatewayConfig(origins = setOf(MI_FITNESS), pageSize = 50),
        sdk: Int = 34,
    ) = PlatformHealthRecordsGateway(client, permissions, config, sdk)

    private fun import(g: HealthRecordsGateway, opts: ImportOptions = options): ImportResult =
        runBlocking { HealthConnectImporter(g).import(window, opts) }

    private fun completed(g: HealthRecordsGateway, opts: ImportOptions = options) = import(g, opts) as ImportResult.Completed

    // --- Constructores de registros sintéticos ---

    private fun md(id: String, origin: String = MI_FITNESS, device: Device? = null): Metadata =
        Metadata.Builder()
            .setId(id)
            .setDataOrigin(DataOrigin.Builder().setPackageName(origin).build())
            .setLastModifiedTime(T0)
            .setClientRecordVersion(3)
            .apply { if (device != null) setDevice(device) }
            .build()

    private fun exercise(
        id: String,
        type: Int = HcExerciseTypes.RUNNING,
        from: Instant = at(0),
        to: Instant = at(30),
        origin: String = MI_FITNESS,
        segments: List<ExerciseSegment> = emptyList(),
        laps: List<ExerciseLap> = emptyList(),
        route: ExerciseRoute? = null,
        device: Device? = null,
    ): ExerciseSessionRecord =
        ExerciseSessionRecord.Builder(md(id, origin, device), from, to, type)
            .setStartZoneOffset(PLUS_ONE)
            .setEndZoneOffset(PLUS_ONE)
            .setSegments(segments)
            .setLaps(laps)
            .apply { if (route != null) setRoute(route) }
            .build()

    private fun distance(id: String, from: Int, to: Int, m: Double, origin: String = MI_FITNESS) =
        DistanceRecord.Builder(md(id, origin), at(from.toLong()), at(to.toLong()), Length.fromMeters(m)).build()

    private fun heart(id: String, vararg bpmAtMinute: Pair<Int, Long>, origin: String = MI_FITNESS) =
        HeartRateRecord.Builder(
            md(id, origin),
            at(bpmAtMinute.first().first.toLong()),
            // Fin posterior a la última muestra: la plataforma puede tratar el fin como exclusivo.
            at(bpmAtMinute.last().first.toLong() + 1),
            bpmAtMinute.map { (m, bpm) -> HeartRateRecord.HeartRateSample(bpm, at(m.toLong())) },
        ).build()

    private val syntheticRoute = ExerciseRoute(
        listOf(
            ExerciseRoute.Location.Builder(at(1), 10.0, 20.0).setAltitude(Length.fromMeters(5.0)).build(),
            ExerciseRoute.Location.Builder(at(2), 10.001, 20.001).setHorizontalAccuracy(Length.fromMeters(3.0)).build(),
        ),
    )

    // --- Consulta: origen, ventana y página ---

    @Test
    fun sessionQuery_filtersOriginAndWindowBeforeReading() {
        val client = FakeClient()
        runBlocking { gateway(client).readSessions(window, null) }
        val (type, request) = client.requests.single()
        assertEquals(ExerciseSessionRecord::class.java, type)
        assertEquals(setOf(MI_FITNESS), request.dataOrigins.map { it.packageName }.toSet())
        val filter = request.timeRangeFilter as TimeInstantRangeFilter
        assertEquals(window.start, filter.startTime)
        assertEquals(window.end, filter.endTime)
        assertEquals(50, request.pageSize)
        assertEquals(NO_PAGE_TOKEN, request.pageToken)
    }

    @Test
    fun configurableOrigins_areAllSentInTheQuery() {
        val client = FakeClient()
        val config = PlatformGatewayConfig(origins = setOf(MI_FITNESS, OTHER_APP))
        runBlocking { gateway(client, config = config).readSessions(window, null) }
        assertEquals(setOf(MI_FITNESS, OTHER_APP), client.requests.single().second.dataOrigins.map { it.packageName }.toSet())
        assertEquals(setOf(MI_FITNESS), PlatformGatewayConfig().origins)
    }

    @Test
    fun emptyWindow_doesNotQuery() {
        val client = FakeClient()
        val page = runBlocking { gateway(client).readSessions(TimeInterval(at(5), at(5)), null) }
        assertTrue(page.items.isEmpty())
        assertNull(page.nextPageToken)
        assertTrue(client.requests.isEmpty())
    }

    @Test
    fun pagination_followsPlatformTokensUntilMinusOne() {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(
                listOf(exercise("p1", from = at(0), to = at(10))),
                listOf(exercise("p2", from = at(60), to = at(70))),
            )
        }
        val result = completed(gateway(client))
        assertEquals(setOf("p1", "p2"), result.workouts.map { it.key.externalId }.toSet())
        val sessionRequests = client.requests.filter { it.first == ExerciseSessionRecord::class.java }.map { it.second.pageToken }
        assertEquals(listOf(NO_PAGE_TOKEN, 1L), sessionRequests)
    }

    @Test
    fun invalidOrRepeatedPageToken_isRejected() {
        val client = FakeClient()
        val g = gateway(client)
        try {
            runBlocking { g.readSessions(window, "x") }
            fail("token no válido aceptado")
        } catch (_: IllegalArgumentException) {
        }
        client.fixedNextToken = 7
        try {
            runBlocking { g.readSessions(window, "7") }
            fail("paginación repetida aceptada")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun associatedPagination_repeatedTokenStops() {
        val client = FakeClient().apply { fixedNextToken = 2 }
        try {
            runBlocking { gateway(client).readAssociated(TimeInterval(at(0), at(30)), MI_FITNESS, setOf(HcMetric.STEPS)) }
            fail("bucle de paginación no detectado")
        } catch (_: IllegalStateException) {
        }
        assertEquals(2, client.requests.size)
    }

    // --- Mezcla de fuentes ---

    @Test
    fun foreignOriginRecords_areDroppedEvenIfReturned() {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("mine"), exercise("theirs", origin = OTHER_APP)))
            pages[DistanceRecord::class.java] = listOf(listOf(distance("d1", 0, 30, 4000.0), distance("dx", 0, 30, 9999.0, OTHER_APP)))
            pages[HeartRateRecord::class.java] = listOf(listOf(heart("h1", 5 to 120L), heart("hx", 6 to 180L, origin = OTHER_APP)))
        }
        val w = completed(gateway(client)).workouts.single()
        assertEquals("mine", w.key.externalId)
        assertEquals(4000.0, w.session.totals.distanceM!!, 1e-9)
        val hr = w.session.samples.single { it.type == SampleType.HEART_RATE }
        assertEquals(listOf(120.0), hr.points.map { it.value })
        // Cada métrica se consulta sólo con el origen de la sesión.
        client.requests.filter { it.first != ExerciseSessionRecord::class.java }
            .forEach { (_, r) -> assertEquals(setOf(MI_FITNESS), r.dataOrigins.map { it.packageName }.toSet()) }
    }

    @Test
    fun readAssociated_rejectsUnconfiguredOrigin() {
        val client = FakeClient()
        try {
            runBlocking { gateway(client).readAssociated(TimeInterval(at(0), at(30)), OTHER_APP, setOf(HcMetric.DISTANCE)) }
            fail("origen no configurado aceptado")
        } catch (_: IllegalArgumentException) {
        }
        assertTrue(client.requests.isEmpty())
    }

    @Test
    fun associatedWindow_isWidenedSoCrossingRecordsAreFlagged() {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("c1", from = at(0), to = at(30))))
            pages[DistanceRecord::class.java] = listOf(listOf(distance("dc", -10, 15, 1000.0)))
        }
        val config = PlatformGatewayConfig(origins = setOf(MI_FITNESS), associatedMargin = Duration.ofMinutes(20))
        val w = completed(gateway(client, config = config)).workouts.single()
        val distanceRequest = client.requests.single { it.first == DistanceRecord::class.java }.second
        val filter = distanceRequest.timeRangeFilter as TimeInstantRangeFilter
        assertEquals(at(-20), filter.startTime)
        assertEquals(at(50), filter.endTime)
        assertNull(w.session.totals.distanceM)
        assertTrue(ImportNote(NoteKind.RECORDS_OUTSIDE_SESSION, HcMetric.DISTANCE) in w.notes)
    }

    // --- Conversión completa ---

    @Test
    fun fullSession_convertsPausesLapsAndAllMetrics() {
        val band = Device.Builder().setManufacturer("Ejemplo").setModel("Banda sintética").setType(Device.DEVICE_TYPE_FITNESS_BAND).build()
        val session = exercise(
            "full",
            segments = listOf(
                ExerciseSegment.Builder(at(10), at(15), ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_PAUSE).build(),
                ExerciseSegment.Builder(at(20), at(22), ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_REST).build(),
            ),
            laps = listOf(
                ExerciseLap.Builder(at(0), at(15)).setLength(Length.fromMeters(2000.0)).build(),
                ExerciseLap.Builder(at(15), at(30)).build(),
            ),
            device = band,
        )
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(session))
            pages[DistanceRecord::class.java] = listOf(listOf(distance("d1", 0, 15, 2000.0)), listOf(distance("d2", 15, 30, 1800.0)))
            pages[StepsRecord::class.java] = listOf(listOf(StepsRecord.Builder(md("st"), at(0), at(30), 4200L).build()))
            pages[ActiveCaloriesBurnedRecord::class.java] =
                listOf(listOf(ActiveCaloriesBurnedRecord.Builder(md("ac"), at(0), at(30), Energy.fromCalories(250_000.0)).build()))
            pages[TotalCaloriesBurnedRecord::class.java] =
                listOf(listOf(TotalCaloriesBurnedRecord.Builder(md("tc"), at(0), at(30), Energy.fromCalories(310_000.0)).build()))
            pages[HeartRateRecord::class.java] = listOf(listOf(heart("h1", 1 to 100L, 2 to 110L, 6 to 140L)))
            pages[SpeedRecord::class.java] = listOf(
                listOf(
                    SpeedRecord.Builder(
                        md("sp"), at(1), at(4),
                        listOf(
                            SpeedRecord.SpeedRecordSample(Velocity.fromMetersPerSecond(2.5), at(1)),
                            SpeedRecord.SpeedRecordSample(Velocity.fromMetersPerSecond(3.0), at(3)),
                        ),
                    ).build(),
                ),
            )
        }
        val w = completed(gateway(client)).workouts.single()
        val s = w.session

        assertEquals(Sport.OUTDOOR_RUN, s.sport)
        assertEquals(HcExerciseTypes.RUNNING, w.rawExerciseType)
        assertEquals(Duration.ofMinutes(30), s.elapsed)
        // Sólo la pausa descuenta; el descanso no.
        assertEquals(Duration.ofMinutes(25), s.activeDuration)
        assertEquals(listOf(2000.0, null), s.laps.map { it.distanceM })
        assertEquals(3800.0, s.totals.distanceM!!, 1e-9)
        assertEquals(4200L, s.totals.steps)
        assertEquals(250.0, s.totals.energy.activeKcal!!, 1e-9)
        assertEquals(310.0, s.totals.energy.totalKcal!!, 1e-9)
        assertEquals(listOf(100.0, 110.0, 140.0), s.samples.single { it.type == SampleType.HEART_RATE }.points.map { it.value })
        assertEquals(listOf(2.5, 3.0), s.samples.single { it.type == SampleType.SPEED }.points.map { it.value })
        assertEquals(PLUS_ONE, s.zone)
        assertEquals(HcDevice("Ejemplo", "Banda sintética", "FITNESS_BAND"), w.reportedDevice)
        assertEquals(SourceVersion(T0, 3), w.version)
        assertFalse(w.notes.any { it.kind == NoteKind.METRIC_NOT_GRANTED })
        // Dos páginas de distancia leídas.
        assertEquals(2, client.typesRequested().count { it == DistanceRecord::class.java })
    }

    @Test
    fun unknownDevice_isAbsentNotGuessed() {
        val client = FakeClient().apply { pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("nodev"))) }
        assertNull(completed(gateway(client)).workouts.single().reportedDevice)
    }

    // --- Permisos ---

    @Test
    fun onlyGrantedMetrics_areQueried() {
        val perms = Permissions(setOf(HcPlatformPermissions.READ_EXERCISE, HcPlatformPermissions.READ_HEART_RATE))
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("g1")))
            pages[HeartRateRecord::class.java] = listOf(listOf(heart("h1", 3 to 120L)))
        }
        val w = completed(gateway(client, perms)).workouts.single()
        assertEquals(setOf(ExerciseSessionRecord::class.java, HeartRateRecord::class.java), client.typesRequested().toSet())
        assertNull(w.session.totals.distanceM)
        assertTrue(ImportNote(NoteKind.METRIC_NOT_GRANTED, HcMetric.DISTANCE) in w.notes)
    }

    @Test
    fun withoutExercisePermission_nothingIsRead() {
        val client = FakeClient()
        val result = import(gateway(client, Permissions(setOf(HcPlatformPermissions.READ_HEART_RATE))))
        assertEquals(ImportResult.PermissionMissing(setOf(HcPermission.READ_EXERCISE)), result)
        assertTrue(client.requests.isEmpty())
    }

    @Test
    fun routePermission_isNeverReportedOnApi34() {
        val on34 = runBlocking { gateway(FakeClient(), sdk = 34).grantedPermissions() }
        val on35 = runBlocking { gateway(FakeClient(), sdk = 35).grantedPermissions() }
        assertFalse(HcPermission.READ_EXERCISE_ROUTES in on34)
        assertTrue(HcPermission.READ_EXERCISE_ROUTES in on35)
    }

    @Test
    fun revokedBeforeAssociatedRead_givesRevokedWithoutQuerying() {
        val perms = Permissions(allPermissions)
        val client = object : PlatformRecordsClient {
            val inner = FakeClient().apply { pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("r1"))) }
            override suspend fun <T : Record> read(type: Class<T>, request: ReadRecordsRequestUsingFilters<T>): PlatformPage<T> {
                val page = inner.read(type, request)
                // El usuario retira el pulso justo después de leer las sesiones.
                perms.granted = perms.granted - HcPlatformPermissions.READ_HEART_RATE
                return page
            }
        }
        val g = PlatformHealthRecordsGateway(client, perms, PlatformGatewayConfig(origins = setOf(MI_FITNESS)), 34)
        val result = import(g)
        assertEquals(ImportResult.Revoked(setOf(HcPermission.READ_HEART_RATE)), result)
        assertEquals(listOf(ExerciseSessionRecord::class.java), client.inner.typesRequested())
    }

    @Test
    fun securityExceptionDuringRead_becomesRevoked() {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("r2")))
            failOn = StepsRecord::class.java to translateHealthConnectError(android.health.connect.HealthConnectException.ERROR_SECURITY)
        }
        assertEquals(ImportResult.Revoked(setOf(HcPermission.READ_STEPS)), import(gateway(client)))
    }

    @Test
    fun otherPlatformErrors_propagateUnchanged() {
        val client = FakeClient().apply { failOn = ExerciseSessionRecord::class.java to HcReadFailedException(4) }
        try {
            import(gateway(client))
            fail("error de lectura ocultado")
        } catch (e: HcReadFailedException) {
            assertEquals(4, e.errorCode)
        }
    }

    // --- Cancelación ---

    @Test
    fun cancellationDuringAssociatedRead_propagatesWithoutResult() = runBlocking {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("k1")))
            suspendOn = DistanceRecord::class.java
        }
        var result: ImportResult? = null
        val job = launch { result = HealthConnectImporter(gateway(client)).import(window, options) }
        client.entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertNull(result)
        // No se leyó ninguna métrica después de la cancelada.
        assertEquals(DistanceRecord::class.java, client.typesRequested().last())
    }

    @Test
    fun cancellationException_isNotConvertedToRevoked() {
        val client = FakeClient().apply { failOn = ExerciseSessionRecord::class.java to CancellationException("cancelada") }
        try {
            runBlocking { gateway(client).readSessions(window, null) }
            fail("cancelación ocultada")
        } catch (e: HcPermissionRevokedException) {
            fail("cancelación convertida en revocación")
        } catch (_: CancellationException) {
        }
    }

    // --- Rutas ---

    @Test
    fun routes_areNotReadByDefault() {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("rt", route = syntheticRoute)))
        }
        val g = gateway(client, sdk = 35)
        val session = runBlocking { g.readSessions(window, null) }.items.single()
        assertEquals(HcRouteResult.ConsentRequired, session.route)
        assertEquals(HcRouteResult.ConsentRequired, runBlocking { g.requestRoute("rt") })

        val w = completed(gateway(client, sdk = 35), options.copy(includeRoutes = true)).workouts.single()
        assertNull(w.session.route)
        assertTrue(ImportNote(NoteKind.ROUTE_CONSENT_DENIED) in w.notes)
    }

    @Test
    fun routes_readOnlyWhenEnabledGrantedAndApi35() {
        val client = FakeClient().apply {
            pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("rt", route = syntheticRoute)))
        }
        val enabled = PlatformGatewayConfig(origins = setOf(MI_FITNESS), readRoutePoints = true)

        val on34 = runBlocking { gateway(client, config = enabled, sdk = 34).readSessions(window, null) }.items.single()
        assertEquals(HcRouteResult.ConsentRequired, on34.route)

        val on35 = runBlocking { gateway(client, config = enabled, sdk = 35).readSessions(window, null) }.items.single()
        val points = (on35.route as HcRouteResult.Data).points
        assertEquals(2, points.size)
        assertEquals(5.0, points[0].altitudeM!!, 1e-9)
        assertEquals(3.0, points[1].horizontalAccuracyM!!, 1e-9)

        val noRoute = FakeClient().apply { pages[ExerciseSessionRecord::class.java] = listOf(listOf(exercise("nr"))) }
        val plain = runBlocking { gateway(noRoute, config = enabled, sdk = 35).readSessions(window, null) }.items.single()
        assertEquals(HcRouteResult.NoData, plain.route)
    }

    // --- Configuración ---

    @Test
    fun config_rejectsInvalidLimits() {
        listOf<() -> Unit>(
            { PlatformGatewayConfig(origins = emptySet()) },
            { PlatformGatewayConfig(origins = setOf(" ")) },
            { PlatformGatewayConfig(pageSize = 0) },
            { PlatformGatewayConfig(pageSize = 5001) },
            { PlatformGatewayConfig(associatedMargin = Duration.ofMinutes(-1)) },
            { PlatformGatewayConfig(maxPages = 0) },
        ).forEach {
            try {
                it()
                fail("configuración no válida aceptada")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
