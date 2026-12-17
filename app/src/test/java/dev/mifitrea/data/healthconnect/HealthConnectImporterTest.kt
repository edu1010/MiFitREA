package dev.mifitrea.data.healthconnect

import dev.mifitrea.domain.Completeness
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

class HealthConnectImporterTest {

    private val window = TimeInterval(at(-24 * 60), at(24 * 60))
    private val options = ImportOptions(allowedOrigins = setOf(MI_FITNESS), defaultZone = ZoneId.of("Europe/Madrid"))

    private fun run(fake: FakeHealthRecordsGateway, opts: ImportOptions = options): ImportResult =
        runBlocking { HealthConnectImporter(fake.gateway).import(window, opts) }

    private fun completed(fake: FakeHealthRecordsGateway, opts: ImportOptions = options): ImportResult.Completed =
        run(fake, opts) as ImportResult.Completed

    private fun single(fake: FakeHealthRecordsGateway, opts: ImportOptions = options): ImportedWorkout =
        completed(fake, opts).workouts.single()

    private fun ImportedWorkout.has(kind: NoteKind, metric: HcMetric? = null) = ImportNote(kind, metric) in notes

    // S1 · Interior de 20 min con una pausa explícita de 2 min y sin ruta.
    @Test
    fun s1_indoorWithExplicitPause_givesActiveTimeAndNoRoute() {
        val fake = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("s1", segments = listOf(HcSegment(at(8), at(10), HcSegmentKind.PAUSE)))))
        )
        val w = single(fake, options.copy(includeRoutes = true))
        assertEquals(Duration.ofMinutes(18), w.session.activeDuration)
        assertEquals(Duration.ofMinutes(20), w.session.elapsed)
        assertNull(w.session.route)
        assertEquals(Sport.INDOOR_RUN, w.session.sport)
        assertEquals(0, fake.routeRequests)
        assertEquals(Completeness.COMPLETE, w.session.completeness)
    }

    // S2 · Sin segmentos de pausa el tiempo activo es desconocido; un descanso no es una pausa.
    @Test
    fun s2_withoutPauseSegments_activeTimeIsUnknown() {
        val noSegments = single(FakeHealthRecordsGateway(pages = listOf(listOf(session("s2")))))
        assertEquals(Pauses.Unknown, noSegments.session.pauses)
        assertNull(noSegments.session.activeDuration)

        val restOnly = single(
            FakeHealthRecordsGateway(pages = listOf(listOf(session("s2r", segments = listOf(HcSegment(at(5), at(7), HcSegmentKind.REST))))))
        )
        assertNull(restOnly.session.activeDuration)

        val both = single(
            FakeHealthRecordsGateway(
                pages = listOf(
                    listOf(
                        session(
                            "s2b",
                            segments = listOf(
                                HcSegment(at(5), at(7), HcSegmentKind.REST),
                                HcSegment(at(10), at(11), HcSegmentKind.PAUSE),
                                HcSegment(at(10), at(12), HcSegmentKind.PAUSE),
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(Duration.ofMinutes(18), both.session.activeDuration)
    }

    // S3 · Exterior con ruta consentida, hueco de pulso y distancia en dos registros contiguos.
    @Test
    fun s3_outdoorWithRouteGapAndContiguousDistance() {
        val hr = HcSeriesRecord(
            meta("hr1"), at(0), at(20),
            listOf(HcSample(at(1), 100.0), HcSample(at(2), 110.0), HcSample(at(5), 120.0), HcSample(at(6), 121.0)),
        )
        val route = HcRouteResult.Data(
            listOf(HcRoutePoint(at(1), 40.0, -3.0), HcRoutePoint(at(19), 40.01, -3.01))
        )
        val fake = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("s3", type = HcExerciseTypes.RUNNING, route = route))),
            associated = HcAssociatedRecords(
                intervals = mapOf(
                    HcMetric.DISTANCE to listOf(
                        interval("d1", at(0), at(10), 1000.0),
                        interval("d2", at(10), at(20), 1500.0),
                    ),
                ),
                series = mapOf(HcMetric.HEART_RATE to listOf(hr)),
            ),
        )
        val w = single(fake, options.copy(includeRoutes = true))
        assertEquals(2500.0, w.session.totals.distanceM!!, 0.0)
        assertEquals(Sport.OUTDOOR_RUN, w.session.sport)
        assertEquals(2, w.session.route!!.points.size)
        val series = w.session.series(SampleType.HEART_RATE)!!
        assertEquals(4, series.points.size)
        assertEquals(0, fake.routeRequests)
        assertEquals(Completeness.COMPLETE, w.session.completeness)
    }

    @Test
    fun s3_overlappingOrBoundaryCrossingRecords_leaveMetricAbsent() {
        val overlapping = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("o1"))),
            associated = HcAssociatedRecords(
                intervals = mapOf(
                    HcMetric.DISTANCE to listOf(interval("d1", at(0), at(12), 1000.0), interval("d2", at(10), at(20), 1500.0)),
                    HcMetric.STEPS to listOf(interval("p1", at(-5), at(10), 900.0)),
                ),
            ),
        )
        val w = single(overlapping)
        assertNull(w.session.totals.distanceM)
        assertNull(w.session.totals.steps)
        assertTrue(w.has(NoteKind.OVERLAPPING_RECORDS, HcMetric.DISTANCE))
        assertTrue(w.has(NoteKind.RECORDS_OUTSIDE_SESSION, HcMetric.STEPS))
    }

    // S4 · Reimportar no duplica; una versión posterior actualiza y una anterior se ignora.
    @Test
    fun s4_reimportAndVersionReconciliation() {
        val first = FakeHealthRecordsGateway(pages = listOf(listOf(session("s4")), listOf(session("s4"))))
        val a = completed(first).workouts
        assertEquals(1, a.size)
        val stored = mutableMapOf<SessionKey, SourceVersion>()
        VersionReconciler.reconcile(a, stored::get).forEach {
            assertTrue(it is Reconciliation.New)
            stored[it.workout.key] = it.workout.version
        }

        val again = completed(FakeHealthRecordsGateway(pages = listOf(listOf(session("s4"))))).workouts
        assertTrue(VersionReconciler.reconcile(again, stored::get).single() is Reconciliation.Unchanged)

        val newer = completed(FakeHealthRecordsGateway(pages = listOf(listOf(session("s4", modified = at(60)))))).workouts
        val upd = VersionReconciler.reconcile(newer, stored::get).single()
        assertTrue(upd is Reconciliation.Updated)
        stored[upd.workout.key] = upd.workout.version

        assertTrue(VersionReconciler.reconcile(a, stored::get).single() is Reconciliation.Stale)

        val mixedBatch = a + newer
        assertEquals(at(60), VersionReconciler.collapse(mixedBatch).single().version.lastModified)
    }

    // S5 · Sesión que cruza medianoche en +01:00: una ficha con el día de inicio.
    @Test
    fun s5_crossesMidnight_singleCardOnStartDay() {
        val start = java.time.Instant.parse("2026-01-10T22:40:00Z") // 23:40 en +01:00
        val end = java.time.Instant.parse("2026-01-10T23:25:00Z") //   00:25 del día siguiente
        val fake = FakeHealthRecordsGateway(pages = listOf(listOf(session("s5", start = start, end = end))))
        val w = single(fake)
        assertEquals(LocalDate.of(2026, 1, 10), w.session.localDay())
        assertEquals(LocalDate.of(2026, 1, 11), w.session.localEnd().toLocalDate())
        assertFalse(w.has(NoteKind.ZONE_ASSUMED))
    }

    // S6 · Dos orígenes en el mismo intervalo: no se mezclan.
    @Test
    fun s6_otherOriginsAreIgnoredAndNeverMixed() {
        val fake = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("mine"), session("theirs", origin = OTHER_APP))),
            associated = HcAssociatedRecords(
                intervals = mapOf(
                    HcMetric.DISTANCE to listOf(
                        interval("d-mine", at(0), at(20), 2000.0),
                        interval("d-theirs", at(0), at(20), 9999.0, origin = OTHER_APP),
                    ),
                ),
                series = mapOf(
                    HcMetric.HEART_RATE to listOf(
                        HcSeriesRecord(meta("hr-theirs", OTHER_APP), at(0), at(20), listOf(HcSample(at(3), 150.0))),
                    ),
                ),
            ),
        )
        val result = completed(fake)
        val w = result.workouts.single()
        assertEquals(1, result.skippedOtherOrigins)
        assertEquals("hc:$MI_FITNESS", w.session.source.id)
        assertEquals(2000.0, w.session.totals.distanceM!!, 0.0)
        assertNull(w.session.series(SampleType.HEART_RATE))
    }

    // S7 · Tipo desconocido y energía total ausente.
    @Test
    fun s7_unknownTypeAndMissingTotalEnergy() {
        val fake = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("s7", type = 4242))),
            associated = HcAssociatedRecords(
                intervals = mapOf(HcMetric.ACTIVE_ENERGY to listOf(interval("e1", at(0), at(20), 150.0))),
            ),
        )
        val w = single(fake)
        assertEquals(Sport.OTHER, w.session.sport)
        assertEquals(4242, w.rawExerciseType)
        assertTrue(w.has(NoteKind.SPORT_UNMAPPED))
        assertEquals(150.0, w.session.totals.energy.activeKcal!!, 0.0)
        assertNull(w.session.totals.energy.totalKcal)
        assertNull(w.session.totals.distanceM)
        assertNull(w.session.totals.steps)
    }

    @Test
    fun walkingIsOutdoorOnlyWithSourceRoute() {
        val indoor = single(FakeHealthRecordsGateway(pages = listOf(listOf(session("w1", type = HcExerciseTypes.WALKING)))))
        assertEquals(Sport.OTHER, indoor.session.sport)
        val outdoor = single(
            FakeHealthRecordsGateway(
                pages = listOf(listOf(session("w2", type = HcExerciseTypes.WALKING, route = HcRouteResult.ConsentRequired)))
            ),
        )
        assertEquals(Sport.OUTDOOR_WALK, outdoor.session.sport)
        assertTrue(outdoor.has(NoteKind.SPORT_FROM_ROUTE))
    }

    @Test
    fun missingMetricPermission_leavesNullNotZero() {
        val fake = FakeHealthRecordsGateway(
            granted = setOf(HcPermission.READ_EXERCISE),
            pages = listOf(listOf(session("p1"))),
            associated = HcAssociatedRecords(intervals = mapOf(HcMetric.DISTANCE to listOf(interval("d", at(0), at(20), 10.0)))),
        )
        val w = single(fake)
        assertNull(w.session.totals.distanceM)
        assertTrue(w.has(NoteKind.METRIC_NOT_GRANTED, HcMetric.DISTANCE))
    }

    @Test
    fun withoutExercisePermission_nothingIsRead() {
        val fake = FakeHealthRecordsGateway(granted = setOf(HcPermission.READ_DISTANCE), pages = listOf(listOf(session("x"))))
        val r = run(fake)
        assertEquals(ImportResult.PermissionMissing(setOf(HcPermission.READ_EXERCISE)), r)
        assertEquals(0, fake.sessionReads)
    }

    @Test
    fun revocationMidway_returnsRevokedWithoutCheckpoint() {
        val fake = FakeHealthRecordsGateway(pages = listOf(listOf(session("r1")), listOf(session("r2"))))
        fake.revokeAfterPage = 0
        val r = run(fake)
        assertTrue(r is ImportResult.Revoked)
        assertEquals(2, fake.sessionReads)
    }

    @Test
    fun cancellation_propagatesAndProducesNoResult() = runBlocking {
        val fake = FakeHealthRecordsGateway(pages = listOf(listOf(session("c1")), listOf(session("c2"))))
        fake.suspendOnPage = 1
        var result: ImportResult? = null
        val job = launch { result = HealthConnectImporter(fake.gateway).import(window, options) }
        fake.entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertNull(result)
    }

    @Test
    fun routeOnlyWithSimulatedConsent() {
        val routed = { id: String -> session(id, type = HcExerciseTypes.RUNNING, route = HcRouteResult.ConsentRequired) }

        val off = FakeHealthRecordsGateway(pages = listOf(listOf(routed("a"))))
        val wOff = single(off)
        assertNull(wOff.session.route)
        assertTrue(wOff.has(NoteKind.ROUTE_OMITTED))
        assertEquals(0, off.routeRequests)
        assertEquals(Completeness.COMPLETE, wOff.session.completeness)

        val noPerm = FakeHealthRecordsGateway(granted = ALL_PERMISSIONS - HcPermission.READ_EXERCISE_ROUTES, pages = listOf(listOf(routed("b"))))
        val wNoPerm = single(noPerm, options.copy(includeRoutes = true))
        assertTrue(wNoPerm.has(NoteKind.ROUTE_NOT_GRANTED))
        assertEquals(0, noPerm.routeRequests)

        val denied = FakeHealthRecordsGateway(pages = listOf(listOf(routed("c"))))
        val wDenied = single(denied, options.copy(includeRoutes = true))
        assertNull(wDenied.session.route)
        assertTrue(wDenied.has(NoteKind.ROUTE_CONSENT_DENIED))
        assertEquals(Completeness.PARTIAL, wDenied.session.completeness)

        val granted = FakeHealthRecordsGateway(
            pages = listOf(listOf(routed("d"))),
            routeAnswers = mapOf("d" to HcRouteResult.Data(listOf(HcRoutePoint(at(2), 40.0, -3.0), HcRoutePoint(at(30), 40.0, -3.0)))),
        )
        val wGranted = single(granted, options.copy(includeRoutes = true))
        assertEquals(1, wGranted.session.route!!.points.size)
        assertTrue(wGranted.has(NoteKind.ROUTE_POINTS_DISCARDED))
        assertEquals(1, granted.routeRequests)
    }

    @Test
    fun noAutomaticBand10Attribution() {
        val w = single(FakeHealthRecordsGateway(pages = listOf(listOf(session("n1")))))
        assertNull(w.reportedDevice)
        assertEquals(Provenance.IMPORTED, w.session.source.provenance)
        assertEquals(WorkoutNormalizer.INTERMEDIARY, w.session.source.intermediary)
        val text = (w.session.source.id + w.session.source.intermediary).lowercase()
        assertFalse(text.contains("band"))

        val declared = HcDevice("ExampleMaker", "Example Model", "watch")
        val w2 = single(FakeHealthRecordsGateway(pages = listOf(listOf(session("n2", device = declared)))))
        assertEquals(declared, w2.reportedDevice)
        assertEquals("hc:$MI_FITNESS", w2.session.source.id)
    }

    @Test
    fun missingOffset_usesDefaultZoneAndSaysSo() {
        val w = single(FakeHealthRecordsGateway(pages = listOf(listOf(session("z", offset = null)))))
        assertEquals(ZoneId.of("Europe/Madrid"), w.session.zone)
        assertTrue(w.has(NoteKind.ZONE_ASSUMED))
    }

    @Test
    fun inconsistentEnergyAndInvalidIntervals() {
        val fake = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("e"), session("bad", start = at(10), end = at(10)))),
            associated = HcAssociatedRecords(
                intervals = mapOf(
                    HcMetric.ACTIVE_ENERGY to listOf(interval("a", at(0), at(20), 300.0)),
                    HcMetric.TOTAL_ENERGY to listOf(interval("t", at(0), at(20), 200.0)),
                ),
            ),
        )
        val r = completed(fake)
        val w = r.workouts.single()
        assertNull(w.session.totals.energy.activeKcal)
        assertNull(w.session.totals.energy.totalKcal)
        assertTrue(w.has(NoteKind.ENERGY_INCONSISTENT))
        assertEquals("bad", r.rejected.single().healthConnectId)
        assertEquals(window.end, r.checkpoint)
    }

    @Test
    fun conflictingSamplesAtSameInstantAreDropped() {
        val fake = FakeHealthRecordsGateway(
            pages = listOf(listOf(session("hr"))),
            associated = HcAssociatedRecords(
                series = mapOf(
                    HcMetric.HEART_RATE to listOf(
                        HcSeriesRecord(meta("h1"), at(0), at(20), listOf(HcSample(at(1), 90.0), HcSample(at(2), 95.0))),
                        HcSeriesRecord(meta("h2"), at(0), at(20), listOf(HcSample(at(2), 99.0), HcSample(at(3), 97.0))),
                    ),
                ),
            ),
        )
        val w = single(fake)
        assertEquals(listOf(at(1), at(3)), w.session.series(SampleType.HEART_RATE)!!.points.map { it.time })
        assertTrue(w.has(NoteKind.CONFLICTING_SAMPLES, HcMetric.HEART_RATE))
    }
}
