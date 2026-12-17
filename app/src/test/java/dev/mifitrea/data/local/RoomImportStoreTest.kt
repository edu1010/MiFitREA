package dev.mifitrea.data.local

import dev.mifitrea.data.healthconnect.ALL_PERMISSIONS
import dev.mifitrea.data.healthconnect.FakeHealthRecordsGateway
import dev.mifitrea.data.healthconnect.HcAssociatedRecords
import dev.mifitrea.data.healthconnect.HcExerciseTypes
import dev.mifitrea.data.healthconnect.HcMetric
import dev.mifitrea.data.healthconnect.HcPermission
import dev.mifitrea.data.healthconnect.HcSample
import dev.mifitrea.data.healthconnect.HcSeriesRecord
import dev.mifitrea.data.healthconnect.HealthConnectImporter
import dev.mifitrea.data.healthconnect.ImportNote
import dev.mifitrea.data.healthconnect.ImportOptions
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.ImportedWorkout
import dev.mifitrea.data.healthconnect.MI_FITNESS
import dev.mifitrea.data.healthconnect.MI_FITNESS_PACKAGE
import dev.mifitrea.data.healthconnect.NoteKind
import dev.mifitrea.data.healthconnect.OTHER_APP
import dev.mifitrea.data.healthconnect.SourceVersion
import dev.mifitrea.data.healthconnect.T0
import dev.mifitrea.data.healthconnect.WorkoutNormalizer
import dev.mifitrea.data.healthconnect.at
import dev.mifitrea.data.healthconnect.interval
import dev.mifitrea.data.healthconnect.meta
import dev.mifitrea.data.healthconnect.session
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.StoreTransaction
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.WorkoutSession
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Confirmación de importaciones B1 (Health Connect → Room). Todos los datos son inventados: lote generado con el
 * lector real sobre una pasarela simulada, sin permisos ni plataforma.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomImportStoreTest {

    private val files = mutableListOf<File>()
    private val open = mutableListOf<RoomWorkoutStore>()
    private val now = Instant.parse("2026-12-01T12:00:00Z")

    private fun newFile() = newDbFile().also { files += it }
    private fun openOn(file: File) = RoomWorkoutStore.openFile(appContext(), file).also {
        it.clock = Clock.fixed(now, ZoneOffset.UTC)
        open += it
    }
    private fun RoomWorkoutStore.closeNow() { close(); open -= this }

    @After fun cleanUp() {
        open.forEach { runCatching { it.close() } }
        files.forEach { it.deleteDb() }
    }

    // ---------- datos ficticios ----------

    private val hcSource = WorkoutNormalizer.sourceFor(MI_FITNESS_PACKAGE)
    private fun key(id: String) = SessionKey(hcSource.id, id)
    private val window = TimeInterval(at(-24 * 60), at(24 * 60))
    private val options = ImportOptions(allowedOrigins = setOf(MI_FITNESS), defaultZone = ZoneId.of("Europe/Madrid"))

    /** Cinta de 20 min con distancia, pasos y pulso; bici estática de 30 min una hora después, sin métricas. */
    private fun gateway(
        modified: Instant = T0,
        distance: Double = 3_000.0,
        granted: Set<HcPermission> = ALL_PERMISSIONS,
        extra: List<dev.mifitrea.data.healthconnect.HcExerciseSession> = emptyList(),
    ) = FakeHealthRecordsGateway(
        granted = granted,
        pages = listOf(
            listOf(
                session("run-1", modified = modified),
                session("bike-1", type = HcExerciseTypes.BIKING_STATIONARY, start = at(60), end = at(90)),
            ) + extra,
        ),
        associated = HcAssociatedRecords(
            intervals = mapOf(
                HcMetric.DISTANCE to listOf(interval("d-1", at(0), at(20), distance)),
                HcMetric.STEPS to listOf(interval("st-1", at(0), at(20), 2_500.0)),
            ),
            series = mapOf(
                HcMetric.HEART_RATE to listOf(
                    HcSeriesRecord(meta("hr-1"), at(0), at(20), listOf(HcSample(at(1), 101.0), HcSample(at(2), 112.0))),
                ),
            ),
        ),
    )

    private fun read(fake: FakeHealthRecordsGateway, w: TimeInterval = window): ImportResult.Completed =
        runBlocking { HealthConnectImporter(fake.gateway).import(w, options) } as ImportResult.Completed

    private fun ImportResult.Completed.keys() = workouts.map { it.key }.toSet()
    private fun ImportResult.Completed.workout(id: String) = workouts.single { it.key.externalId == id }

    // ---------- importación, reinicio y repetición ----------

    @Test fun seleccion_explicita_se_guarda_con_procedencia_y_sobrevive_al_reinicio() = runBlocking<Unit> {
        val file = newFile()
        val batch = read(gateway())
        val r = openOn(file).let { s -> s.confirmImport(batch, batch.keys()).also { s.closeNow() } }
        assertEquals(ImportCommitStatus.COMPLETED, r.status)
        assertEquals(2, r.created)
        assertTrue(r.checkpointAdvanced)
        assertEquals(window.end, r.checkpoint)
        assertTrue(r.blockers.isEmpty())

        val store = openOn(file)
        assertEquals(batch.workout("run-1").session, store.get(key("run-1")))
        assertEquals(batch.workout("bike-1").session, store.get(key("bike-1")))
        val run = store.get(key("run-1"))!!
        assertEquals(Provenance.IMPORTED, run.source.provenance)
        assertEquals(WorkoutNormalizer.INTERMEDIARY, run.source.intermediary)
        assertEquals(3_000.0, run.totals.distanceM!!, 0.0)
        assertNull(store.get(key("bike-1"))!!.totals.distanceM) // ausente, no 0

        val p = store.importProvenance(key("run-1"))!!
        assertEquals(MI_FITNESS_PACKAGE, p.origin)
        assertEquals(WorkoutNormalizer.INTERMEDIARY, p.intermediary)
        assertEquals(SourceVersion(T0, 0), p.version)
        assertEquals(HcExerciseTypes.RUNNING_TREADMILL, p.rawExerciseType)
        assertEquals(now, p.confirmedAt)
        assertTrue(p.retainedMetrics.isEmpty())
        val bike = store.importProvenance(key("bike-1"))!!
        assertEquals(HcExerciseTypes.BIKING_STATIONARY, bike.rawExerciseType)
        assertEquals(batch.workout("bike-1").notes, bike.notes)

        val st = store.syncState(hcSource.id)!!
        assertEquals(window.end.toString(), st.confirmedCursor)
        assertEquals(now, st.lastCompletedAt)
        assertNull(st.lastError)
        assertEquals(2, store.rowCounts()[T_IMPORT_PROVENANCE])
    }

    @Test fun repetir_la_importacion_no_duplica_ni_retrocede_la_marca() = runBlocking<Unit> {
        val file = newFile()
        val batch = read(gateway())
        openOn(file).apply { confirmImport(batch, batch.keys()); closeNow() }

        val store = openOn(file)
        val again = store.confirmImport(read(gateway()), batch.keys())
        assertEquals(ImportCommitStatus.COMPLETED, again.status)
        assertEquals(0, again.created)
        assertEquals(0, again.updated)
        assertEquals(2, again.unchanged)
        assertFalse(again.checkpointAdvanced)
        assertEquals(setOf(CheckpointBlocker.CHECKPOINT_NOT_NEWER), again.blockers)
        assertEquals(2, store.all().size)

        // Un lote de una ventana anterior completo tampoco retrocede la marca.
        val earlier = read(gateway(), TimeInterval(at(-24 * 60), at(12 * 60)))
        val r = store.confirmImport(earlier, earlier.keys())
        assertFalse(r.checkpointAdvanced)
        assertEquals(window.end.toString(), store.syncState(hcSource.id)!!.confirmedCursor)
    }

    // ---------- actualizaciones y versiones ----------

    @Test fun version_nueva_actualiza_y_version_antigua_se_ignora() = runBlocking<Unit> {
        val file = newFile()
        val v1 = read(gateway())
        val order = openOn(file).let { s -> s.confirmImport(v1, v1.keys()); s.all().map { it.key }.also { s.closeNow() } }

        val later = T0.plusSeconds(3_600)
        val v2 = read(gateway(modified = later, distance = 3_100.0))
        val store = openOn(file)
        val r = store.confirmImport(v2, v2.keys())
        assertEquals(1, r.updated)
        assertEquals(1, r.unchanged)
        assertEquals(3_100.0, store.get(key("run-1"))!!.totals.distanceM!!, 0.0)
        assertEquals(SourceVersion(later, 0), store.importProvenance(key("run-1"))!!.version)
        // El orden de primera inserción se conserva al actualizar.
        assertEquals(order, store.all().map { it.key })

        val old = store.confirmImport(v1, v1.keys())
        assertEquals(1, old.stale)
        assertEquals(0, old.updated)
        assertEquals(3_100.0, store.get(key("run-1"))!!.totals.distanceM!!, 0.0)
        assertEquals(SourceVersion(later, 0), store.importProvenance(key("run-1"))!!.version)
    }

    @Test fun releer_con_menos_permisos_conserva_metricas_validas() = runBlocking<Unit> {
        val file = newFile()
        val full = read(gateway())
        openOn(file).apply { confirmImport(full, full.keys()); closeNow() }
        val before = full.workout("run-1").session
        val fewer = ALL_PERMISSIONS - setOf(HcPermission.READ_DISTANCE, HcPermission.READ_HEART_RATE)

        // Misma versión con menos permisos: nada cambia.
        val store = openOn(file)
        val same = store.confirmImport(read(gateway(granted = fewer)), full.keys())
        assertEquals(2, same.unchanged)
        assertEquals(before, store.get(key("run-1")))

        // Versión nueva con menos permisos: se actualiza lo leído y se conservan distancia y pulso anteriores.
        val later = T0.plusSeconds(60)
        val newer = read(gateway(modified = later, granted = fewer))
        assertTrue(ImportNote(NoteKind.METRIC_NOT_GRANTED, HcMetric.DISTANCE) in newer.workout("run-1").notes)
        val r = store.confirmImport(newer, newer.keys())
        assertEquals(1, r.updated)
        assertEquals(1, r.retainedMetricSessions)
        store.closeNow()

        val reopened = openOn(file)
        val run = reopened.get(key("run-1"))!!
        assertEquals(3_000.0, run.totals.distanceM!!, 0.0)
        assertEquals(before.series(SampleType.HEART_RATE), run.series(SampleType.HEART_RATE))
        assertEquals(2_500L, run.totals.steps)
        val p = reopened.importProvenance(key("run-1"))!!
        assertEquals(setOf(HcMetric.DISTANCE, HcMetric.HEART_RATE), p.retainedMetrics)
        assertEquals(SourceVersion(later, 0), p.version)
        assertTrue(ImportNote(NoteKind.METRIC_NOT_GRANTED, HcMetric.DISTANCE) in p.notes)
    }

    @Test fun misma_version_con_menos_datos_no_pierde_informacion() = runBlocking<Unit> {
        val store = openOn(newFile())
        val full = read(gateway())
        store.confirmImport(full, full.keys())
        val before = full.workout("run-1").session

        // Permisos concedidos pero la relectura no trae registros asociados (lectura más pobre, misma versión).
        val poor = FakeHealthRecordsGateway(pages = listOf(listOf(session("run-1"))))
        val batch = read(poor)
        assertNull(batch.workout("run-1").session.totals.distanceM)
        val r = store.confirmImport(batch, batch.keys())
        assertEquals(1, r.unchanged)
        assertEquals(0, r.updated)
        assertEquals(before, store.get(key("run-1")))
        assertEquals(before, store.get(key("run-1"))!!.copy(duplicateOf = null))
    }

    @Test fun misma_version_con_mas_permisos_completa_lo_que_faltaba() = runBlocking<Unit> {
        val store = openOn(newFile())
        val fewer = read(gateway(granted = ALL_PERMISSIONS - HcPermission.READ_STEPS))
        store.confirmImport(fewer, fewer.keys())
        assertNull(store.get(key("run-1"))!!.totals.steps)

        val full = read(gateway())
        val r = store.confirmImport(full, full.keys())
        assertEquals(1, r.updated)
        assertEquals(2_500L, store.get(key("run-1"))!!.totals.steps)
    }

    // ---------- marca: selección vacía, parcial, rechazos ----------

    @Test fun sin_seleccion_no_escribe_nada() = runBlocking<Unit> {
        val store = openOn(newFile())
        val batch = read(gateway())
        val r = store.confirmImport(batch, emptySet())
        assertEquals(ImportCommitStatus.NOTHING_SELECTED, r.status)
        assertEquals(2, r.unselected)
        assertFalse(r.checkpointAdvanced)
        assertTrue(store.all().isEmpty())
        assertNull(store.syncState(hcSource.id))
        assertEquals(0, store.rowCounts()[T_IMPORT_PROVENANCE])
    }

    @Test fun seleccion_parcial_guarda_lo_elegido_sin_avanzar_la_marca() = runBlocking<Unit> {
        val file = newFile()
        val batch = read(gateway())
        val r = openOn(file).let { s -> s.confirmImport(batch, setOf(key("run-1"))).also { s.closeNow() } }
        assertEquals(ImportCommitStatus.PARTIAL, r.status)
        assertEquals(1, r.created)
        assertEquals(1, r.unselected)
        assertEquals(setOf(CheckpointBlocker.UNSELECTED_SESSIONS), r.blockers)
        assertFalse(r.checkpointAdvanced)

        val store = openOn(file)
        assertEquals(listOf(key("run-1")), store.all().map { it.key })
        assertNull(store.syncState(hcSource.id))

        // Completar la selección después sí avanza la marca y no duplica lo ya guardado.
        val rest = store.confirmImport(batch, batch.keys())
        assertEquals(ImportCommitStatus.COMPLETED, rest.status)
        assertEquals(1, rest.created)
        assertEquals(1, rest.unchanged)
        assertTrue(rest.checkpointAdvanced)
        assertEquals(2, store.all().size)
    }

    @Test fun rechazos_del_lector_impiden_avanzar_la_marca() = runBlocking<Unit> {
        val store = openOn(newFile())
        val batch = read(gateway(extra = listOf(session("vacia", start = at(200), end = at(200)))))
        assertEquals(1, batch.rejected.size)
        val r = store.confirmImport(batch, batch.keys())
        assertEquals(ImportCommitStatus.PARTIAL, r.status)
        assertEquals(2, r.created)
        assertEquals(1, r.batchRejected)
        assertEquals(setOf(CheckpointBlocker.BATCH_REJECTIONS), r.blockers)
        assertNull(store.syncState(hcSource.id))
    }

    // ---------- validación de claves y de lote ----------

    @Test fun solo_se_aceptan_claves_del_lote_importadas_coherentes_y_sin_ruta() = runBlocking<Unit> {
        val store = openOn(newFile())
        val good = read(gateway())
        val demo = imported(DemoSessions.t01, "demo-t01")
        val direct = imported(DemoSessions.t01.asSource(BAND, "direct-1"), "direct-1")
        val foreignSource = imported(
            good.workout("bike-1").session.asSource(IMPORT, "f-1"), "f-1",
        )
        val start = good.workout("run-1").session.interval.start
        val withRoute = good.workout("run-1").let { w ->
            w.copy(
                session = w.session.copy(
                    key = key("ruta-1"),
                    route = Route(RouteOrigin.IMPORTED, listOf(RoutePoint(start.plusSeconds(30), 1.0, 2.0))),
                ),
            )
        }
        val batch = good.copy(workouts = good.workouts + listOf(demo, direct, foreignSource, withRoute))
        val selected = batch.keys() + key("no-existe")
        val r = store.confirmImport(batch, selected)

        assertEquals(ImportCommitStatus.PARTIAL, r.status)
        assertEquals(2, r.created)
        assertEquals(KeyRefusal.NOT_IN_BATCH, r.refused[key("no-existe")])
        assertEquals(KeyRefusal.NOT_IMPORTED, r.refused[demo.key])
        assertEquals(KeyRefusal.NOT_IMPORTED, r.refused[direct.key])
        assertEquals(KeyRefusal.SOURCE_INCOHERENT, r.refused[foreignSource.key])
        assertEquals(KeyRefusal.ROUTE_NOT_ALLOWED, r.refused[withRoute.key])
        assertTrue(CheckpointBlocker.REFUSED_KEYS in r.blockers)
        assertEquals(setOf(key("run-1"), key("bike-1")), store.all().map { it.key }.toSet())
        assertEquals(0, store.rowCounts()[T_ROUTE_CHUNK])
        assertNull(store.syncState(hcSource.id))
    }

    @Test fun sesion_que_ya_trae_duplicateOf_se_rechaza() = runBlocking<Unit> {
        val store = openOn(newFile())
        val good = read(gateway())
        val marked = good.workout("run-1").let { w ->
            w.copy(session = w.session.copy(duplicateOf = SessionKey(BAND.id, "band-1")))
        }
        val batch = good.copy(workouts = listOf(marked, good.workout("bike-1")))
        val r = store.confirmImport(batch, batch.keys())
        assertEquals(KeyRefusal.PRESET_DUPLICATE, r.refused[key("run-1")])
        assertEquals(ImportCommitStatus.PARTIAL, r.status)
        assertEquals(listOf(key("bike-1")), store.all().map { it.key })
        assertNull(store.syncState(hcSource.id))

        val onlyMarked = good.copy(workouts = listOf(marked))
        val r2 = store.confirmImport(onlyMarked, onlyMarked.keys())
        assertEquals(ImportCommitStatus.REFUSED, r2.status)
    }

    @Test fun lote_de_otra_app_o_con_varios_origenes_se_rechaza_entero() = runBlocking<Unit> {
        val store = openOn(newFile())
        val other = otherApp(read(gateway()).workout("bike-1"))
        val onlyOther = ImportResult.Completed(listOf(other), emptyList(), 0, window.end)
        val r1 = store.confirmImport(onlyOther, setOf(other.key))
        assertEquals(ImportCommitStatus.REFUSED, r1.status)
        assertEquals(BatchRefusal.ORIGIN_NOT_ALLOWED, r1.batchRefusal)

        val good = read(gateway())
        val mixed = good.copy(workouts = good.workouts + other)
        val r2 = store.confirmImport(mixed, mixed.keys())
        assertEquals(ImportCommitStatus.REFUSED, r2.status)
        assertEquals(BatchRefusal.MIXED_ORIGINS, r2.batchRefusal)
        assertTrue(store.all().isEmpty())
        assertNull(store.syncState(hcSource.id))
        assertNull(store.syncState(WorkoutNormalizer.sourceFor(OTHER_APP).id))
    }

    // ---------- coincidencias entre fuentes ----------

    @Test fun coincidencia_con_sesion_directa_se_enlaza_sin_duplicar() = runBlocking<Unit> {
        val file = newFile()
        val batch = read(gateway())
        val imported = batch.workout("run-1").session
        val direct = imported.copy(key = SessionKey(BAND.id, "band-77"), source = BAND, duplicateOf = null)
        openOn(file).apply { commit(StoreTransaction(upserts = listOf(direct))); closeNow() }

        val store = openOn(file)
        val r = store.confirmImport(batch, batch.keys())
        assertEquals(ImportCommitStatus.COMPLETED, r.status)
        assertEquals(1, r.linkedAsDuplicate)
        assertEquals(direct.key, store.get(key("run-1"))!!.duplicateOf)
        assertNull(store.get(direct.key)!!.duplicateOf)
        assertEquals(3, store.all().size)
        assertEquals(2, store.all().count { it.isCanonical })

        val again = store.confirmImport(batch, batch.keys())
        assertEquals(2, again.unchanged)
        assertEquals(3, store.all().size)
        assertEquals(direct.key, store.get(key("run-1"))!!.duplicateOf)
    }

    @Test fun conflicto_entre_fuentes_se_informa_sin_marcar() = runBlocking<Unit> {
        val store = openOn(newFile())
        val batch = read(gateway())
        val imported = batch.workout("run-1").session
        // Mismo tramo, otro deporte: solapamiento total pero no es la misma sesión.
        val direct = imported.copy(key = SessionKey(BAND.id, "band-88"), source = BAND, sport = Sport.INDOOR_CYCLING)
        store.commit(StoreTransaction(upserts = listOf(direct)))

        val r = store.confirmImport(batch, batch.keys())
        assertEquals(1, r.crossSourceConflicts.size)
        assertEquals(setOf(direct.key, key("run-1")), r.crossSourceConflicts.single().let { setOf(it.a, it.b) })
        assertEquals(0, r.linkedAsDuplicate)
        assertTrue(store.all().all { it.isCanonical })
    }

    // ---------- atomicidad ----------

    @Test fun fallo_antes_de_la_marca_deshace_lote_y_procedencia() = runBlocking<Unit> {
        val file = newFile()
        val batch = read(gateway())
        val store = openOn(file)
        store.beforeImportStateWrite = { throw IllegalStateException("fallo simulado") }
        val r = store.confirmImport(batch, batch.keys())
        assertEquals(ImportCommitStatus.FAILED, r.status)
        assertEquals(setOf(CheckpointBlocker.STORE_FAILED), r.blockers)
        assertTrue(store.all().isEmpty())
        assertEquals(0, store.rowCounts()[T_IMPORT_PROVENANCE])
        assertNull(store.syncState(hcSource.id))

        store.beforeImportStateWrite = null
        val retry = store.confirmImport(batch, batch.keys())
        assertEquals(ImportCommitStatus.COMPLETED, retry.status)
        assertEquals(2, retry.created)
        store.closeNow()
        assertNotNull(openOn(file).syncState(hcSource.id))
    }

    // ---------- auxiliares ----------

    private fun imported(s: WorkoutSession, id: String) = ImportedWorkout(
        session = s, version = SourceVersion(T0, 0), origin = MI_FITNESS_PACKAGE,
        rawExerciseType = HcExerciseTypes.OTHER_WORKOUT, reportedDevice = null, notes = emptySet(),
    ).also { require(it.key.externalId == id) }

    private fun otherApp(w: ImportedWorkout): ImportedWorkout {
        val src = WorkoutNormalizer.sourceFor(OTHER_APP)
        return w.copy(session = w.session.copy(key = SessionKey(src.id, "otra-1"), source = src), origin = OTHER_APP)
    }
}
