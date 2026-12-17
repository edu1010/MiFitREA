package dev.mifitrea.data.local

import android.database.sqlite.SQLiteDatabase
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.DemoWorkoutSource
import dev.mifitrea.domain.FIXED_CLOCK
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.StoreTransaction
import dev.mifitrea.domain.SyncEngine
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncState
import dev.mifitrea.domain.SyncStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomWorkoutStoreTest {

    private val files = mutableListOf<File>()
    private val open = mutableListOf<RoomWorkoutStore>()

    private fun newFile() = newDbFile().also { files += it }
    private fun openOn(file: File) = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
    private fun RoomWorkoutStore.closeNow() { close(); open -= this }

    @After fun cleanUp() {
        open.forEach { runCatching { it.close() } }
        files.forEach { it.deleteDb() }
    }

    // ---------- hito A: demo, reinicio y repetición ----------

    @Test fun demo_sincronizada_sobrevive_al_reinicio_y_repetir_no_duplica() = runBlocking<Unit> {
        val file = newFile()
        val first = openOn(file)
        val r1 = SyncEngine(first, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        assertEquals(SyncStatus.COMPLETED, r1.status)
        assertEquals(2, r1.created)
        first.closeNow()

        val second = openOn(file)
        assertEquals(listOf(DemoSessions.t01, DemoSessions.t02), second.all())
        assertEquals(DemoSessions.t01, second.get(DemoSessions.t01.key))
        assertEquals(DemoSessions.t02, second.get(DemoSessions.t02.key))
        val st = second.syncState(DemoSessions.SOURCE.id)!!
        assertEquals("demo-v1", st.confirmedCursor)
        assertEquals(FIXED_CLOCK.instant(), st.lastCompletedAt)
        assertNull(st.lastError)

        val r2 = SyncEngine(second, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(0, r2.created)
        assertEquals(0, r2.updated)
        assertEquals(2, r2.unchanged)
        second.closeNow()

        val third = openOn(file)
        assertEquals(listOf(DemoSessions.t01, DemoSessions.t02), third.all())
        assertEquals(2, third.rowCounts()[T_SESSION])
        assertTrue(third.pending(DemoSessions.t01.key).isEmpty())
        // Ruta y pausas de T02 íntegras tras dos reaperturas.
        val t02 = third.get(DemoSessions.t02.key)!!
        assertEquals(DemoSessions.t02.route, t02.route)
        assertEquals(DemoSessions.t02.pauses, t02.pauses)
        assertEquals(DemoSessions.t02.laps, t02.laps)
    }

    // ---------- precisión y series largas ----------

    @Test fun sesion_completa_conserva_precision_y_series_largas_en_trozos() = runBlocking<Unit> {
        val file = newFile()
        val s = richSession()
        openOn(file).apply { commit(StoreTransaction(upserts = listOf(s))); closeNow() }

        val store = openOn(file)
        val back = store.get(s.key)!!
        assertEquals(s, back)
        assertEquals(s.interval.start.nano, back.interval.start.nano)
        assertEquals(s.zone, back.zone)
        assertEquals(s.samples.map { it.type }, back.samples.map { it.type }) // orden de lista conservado
        assertEquals(java.lang.Double.doubleToRawLongBits(-0.0), java.lang.Double.doubleToRawLongBits(back.series(SampleType.CADENCE)!!.points[3].value))
        assertEquals(s.series(SampleType.HEART_RATE)!!.gaps(), back.series(SampleType.HEART_RATE)!!.gaps())
        assertTrue(back.series(SampleType.ALTITUDE)!!.points.isEmpty())

        val counts = store.rowCounts()
        val hrChunks = (20_000 + BinaryCodec.SAMPLES_PER_CHUNK - 1) / BinaryCodec.SAMPLES_PER_CHUNK
        assertEquals(hrChunks + 1, counts[T_SAMPLE_CHUNK]) // + 1 trozo de cadencia; la altitud vacía no ocupa trozos
        assertEquals((5_000 + BinaryCodec.ROUTE_POINTS_PER_CHUNK - 1) / BinaryCodec.ROUTE_POINTS_PER_CHUNK, counts[T_ROUTE_CHUNK])
    }

    @Test fun serie_muy_larga_no_crea_filas_grandes() = runBlocking<Unit> {
        // 200 000 muestras (≈ 4 MB codificados) superarían una ventana de cursor en una sola fila.
        val s = richSession(id = "long", hrPoints = 200_000, routePoints = 60_000)
        val store = openOn(newFile())
        store.commit(StoreTransaction(upserts = listOf(s)))
        assertEquals(s, store.get(s.key))
        assertEquals(s, store.all().single())
        val maxRow = maxOf(BinaryCodec.SAMPLES_PER_CHUNK * 20, BinaryCodec.ROUTE_POINTS_PER_CHUNK * 46)
        assertTrue("trozo acotado", maxRow < 256 * 1024)
    }

    @Test fun ausencias_y_parciales_quedan_como_null_y_desconocidas() = runBlocking<Unit> {
        val file = newFile()
        val sparse = sparseSession()
        val noPauses = sparseSession("sparse-2").copy(pauses = Pauses.Documented(emptyList()))
        openOn(file).apply { commit(StoreTransaction(upserts = listOf(sparse, noPauses))); closeNow() }

        val store = openOn(file)
        val a = store.get(sparse.key)!!
        assertEquals(sparse, a)
        assertEquals(Pauses.Unknown, a.pauses)
        assertNull(a.activeDuration)
        assertNull(a.totals.distanceM); assertNull(a.totals.steps); assertNull(a.totals.avgHeartRate)
        assertNull(a.totals.energy.activeKcal); assertNull(a.totals.energy.totalKcal)
        assertNull(a.route)
        assertEquals(dev.mifitrea.domain.Completeness.PARTIAL, a.completeness)
        val b = store.get(noPauses.key)!!
        assertEquals(Pauses.Documented(emptyList()), b.pauses)
        assertEquals(b.elapsed, b.activeDuration)
    }

    @Test fun upsert_sustituye_la_sesion_entera_y_conserva_el_orden() = runBlocking<Unit> {
        val store = openOn(newFile())
        val a = richSession("a", hrPoints = 9_000, routePoints = 3_000)
        val b = sparseSession("b")
        store.commit(StoreTransaction(upserts = listOf(a, b)))
        val a2 = a.copy(route = null, samples = a.samples.take(1), laps = emptyList(), pauses = Pauses.Unknown)
        store.commit(StoreTransaction(upserts = listOf(a2)))
        assertEquals(listOf(a2, b), store.all())
        val counts = store.rowCounts()
        assertEquals(0, counts[T_ROUTE_CHUNK])
        assertEquals(1, counts[T_SAMPLE_CHUNK])
        // Mismo commit con la misma clave dos veces: gana la última, como en memoria.
        val b2 = b.copy(sport = dev.mifitrea.domain.Sport.OTHER)
        store.commit(StoreTransaction(upserts = listOf(b, b2)))
        assertEquals(b2, store.get(b.key))
        assertEquals(2, store.all().size)
    }

    @Test fun duplicado_entre_fuentes_se_conserva_con_su_enlace() = runBlocking<Unit> {
        val file = newFile()
        val direct = DemoSessions.t02.asSource(BAND, "w-1")
        val imported = DemoSessions.t02.asSource(IMPORT, "f-1").copy(duplicateOf = direct.key)
        openOn(file).apply { commit(StoreTransaction(upserts = listOf(direct, imported))); closeNow() }
        val store = openOn(file)
        assertEquals(listOf(direct, imported), store.all())
        assertEquals(direct.key, store.get(imported.key)!!.duplicateOf)
        assertEquals("archivo-sintetico", store.get(imported.key)!!.source.intermediary)
    }

    // ---------- pendientes y cursor ----------

    @Test fun pendientes_y_cursor_persisten_y_se_borran() = runBlocking<Unit> {
        val file = newFile()
        val key = SessionKey(BAND.id, "orphan-1")
        val t0 = Instant.parse("2026-11-20T07:00:00.000000001Z")
        // 6 000 muestras ≈ 120 KB: el fragmento ocupa varios trozos de 64 KB.
        val samples = SessionFragment.Samples(key, SampleSeries(SampleType.HEART_RATE, Duration.ofSeconds(1),
            List(6_000) { Sample(t0.plusSeconds(it.toLong()), 70.0 + it % 50 / 7.0) }))
        val route = SessionFragment.RouteData(key, Route(RouteOrigin.DEVICE, listOf(RoutePoint(t0, 1.5, -2.25, null, 3.0))))
        val summary = DemoSessions.fragments(DemoSessions.t01.asSource(BAND, "orphan-1"))[0]
        val state = SyncState(
            sourceId = BAND.id, confirmedCursor = "c-17", lastCompletedAt = null,
            lastAttemptAt = Instant.parse("2026-12-01T09:00:00.987654321Z"),
            lastError = SyncError.INCOMPLETE_SESSIONS, unacknowledgedCursor = "c-18",
        )
        openOn(file).apply {
            commit(StoreTransaction(pending = mapOf(key to listOf(samples, route, summary)), syncState = state))
            assertTrue(rowCounts()[T_PENDING_CHUNK]!! > 3)
            closeNow()
        }

        val store = openOn(file)
        assertEquals(listOf(samples, route, summary), store.pending(key))
        assertEquals(state, store.syncState(BAND.id))
        assertNull(store.syncState("otra-fuente"))
        assertTrue(store.all().isEmpty())

        store.commit(StoreTransaction(pending = mapOf(key to emptyList())))
        assertTrue(store.pending(key).isEmpty())
        assertEquals(0, store.rowCounts()[T_PENDING_CHUNK])
        assertEquals(state, store.syncState(BAND.id)) // un commit sin estado no lo toca

        val next = state.copy(confirmedCursor = "c-18", lastError = null, unacknowledgedCursor = null, lastCompletedAt = FIXED_CLOCK.instant())
        store.commit(StoreTransaction(syncState = next))
        assertEquals(next, store.syncState(BAND.id))
    }

    // ---------- atomicidad ----------

    @Test fun fallo_dentro_de_la_transaccion_deshace_sesiones_pendientes_y_cursor() = runBlocking<Unit> {
        val file = newFile()
        val store = openOn(file)
        val a = DemoSessions.t01.asSource(BAND, "a")
        val orphan = SessionKey(BAND.id, "orphan")
        val oldPending = listOf(DemoSessions.fragments(DemoSessions.t02.asSource(BAND, "orphan"))[1])
        val oldState = SyncState(BAND.id, confirmedCursor = "c1")
        store.commit(StoreTransaction(upserts = listOf(a), pending = mapOf(orphan to oldPending), syncState = oldState))
        val before = store.rowCounts()

        store.beforeStateWrite = { throw IllegalStateException("fallo simulado") }
        val changedA = a.copy(samples = emptyList(), received = setOf(dev.mifitrea.domain.FragmentKind.SUMMARY))
        val b = richSession("b", hrPoints = 9_000, routePoints = 3_000)
        try {
            store.commit(StoreTransaction(
                upserts = listOf(changedA, b),
                pending = mapOf(orphan to emptyList(), SessionKey(BAND.id, "nuevo") to oldPending.map { (it as SessionFragment.Samples).copy(key = SessionKey(BAND.id, "nuevo")) }),
                syncState = oldState.copy(confirmedCursor = "c2"),
            ))
            fail("el commit debía fallar")
        } catch (_: IllegalStateException) { }
        store.beforeStateWrite = null

        assertEquals(listOf(a), store.all())
        assertEquals(oldPending, store.pending(orphan))
        assertTrue(store.pending(SessionKey(BAND.id, "nuevo")).isEmpty())
        assertEquals(oldState, store.syncState(BAND.id))
        assertEquals(before, store.rowCounts())

        // Tras el fallo la base sigue usable y lo deshecho no reaparece al reabrir.
        store.commit(StoreTransaction(syncState = oldState.copy(lastError = SyncError.STORE_FAILED)))
        store.closeNow()
        val reopened = openOn(file)
        assertEquals(listOf(a), reopened.all())
        assertEquals(SyncError.STORE_FAILED, reopened.syncState(BAND.id)!!.lastError)
        assertEquals("c1", reopened.syncState(BAND.id)!!.confirmedCursor)
    }

    @Test fun fallo_de_validacion_antes_de_escribir_no_cambia_nada() = runBlocking<Unit> {
        val store = openOn(newFile())
        val a = DemoSessions.t01.asSource(BAND, "a")
        store.commit(StoreTransaction(upserts = listOf(a)))
        val wrongKey = DemoSessions.fragments(DemoSessions.t02.asSource(BAND, "x"))[1]
        try {
            store.commit(StoreTransaction(
                upserts = listOf(richSession("b", hrPoints = 100, routePoints = 10)),
                pending = mapOf(SessionKey(BAND.id, "y") to listOf(wrongKey)),
                syncState = SyncState(BAND.id, confirmedCursor = "c9"),
            ))
            fail("clave de pendiente incoherente")
        } catch (_: IllegalArgumentException) { }
        assertEquals(listOf(a), store.all())
        assertNull(store.syncState(BAND.id))
    }

    @Test fun sync_con_fallo_de_escritura_no_avanza_el_cursor_y_el_reintento_completa() = runBlocking<Unit> {
        val file = newFile()
        val store = openOn(file)
        var failures = 1
        store.beforeStateWrite = { if (failures-- > 0) throw IllegalStateException("disco lleno simulado") }
        val r1 = SyncEngine(store, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        assertEquals(SyncStatus.FAILED, r1.status)
        assertEquals(SyncError.STORE_FAILED, r1.error)
        assertTrue(store.all().isEmpty())
        assertNull(store.syncState(DemoSessions.SOURCE.id)!!.confirmedCursor)
        store.closeNow()

        val again = openOn(file)
        val r2 = SyncEngine(again, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(DemoSessions.all, again.all())
        assertEquals("demo-v1", again.syncState(DemoSessions.SOURCE.id)!!.confirmedCursor)
    }

    // ---------- ciclo de vida ----------

    @Test fun instancia_de_aplicacion_es_unica_y_se_puede_reabrir() = runBlocking<Unit> {
        val a = RoomWorkoutStore.open(appContext())
        val b = RoomWorkoutStore.open(appContext())
        assertSame(a, b)
        a.commit(StoreTransaction(syncState = SyncState("singleton-test", confirmedCursor = "x")))
        a.close()
        val c = RoomWorkoutStore.open(appContext())
        assertNotSame(a, c)
        assertEquals("x", c.syncState("singleton-test")!!.confirmedCursor)
        assertTrue(appContext().getDatabasePath(RoomWorkoutStore.DATABASE_NAME).exists())
        c.close()
        appContext().deleteDatabase(RoomWorkoutStore.DATABASE_NAME)
    }

    @Test fun instancias_independientes_no_comparten_datos() = runBlocking<Unit> {
        val x = openOn(newFile()); val y = openOn(newFile())
        x.commit(StoreTransaction(upserts = listOf(DemoSessions.t01)))
        assertEquals(1, x.all().size)
        assertTrue(y.all().isEmpty())
    }

    @Test fun version_desconocida_no_destruye_el_historial() = runBlocking<Unit> {
        val file = newFile()
        openOn(file).apply { commit(StoreTransaction(upserts = DemoSessions.all)); closeNow() }
        // Simula una base escrita por una versión futura de la app (bajada de versión sin migración).
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = WorkoutDatabase.VERSION + 1 }

        val store = openOn(file)
        try {
            store.all()
            fail("Room debía negarse a abrir sin migración")
        } catch (e: Exception) {
            // Room informa de la migración ausente (IllegalStateException, posiblemente envuelta).
            assertNotNull(e)
        }
        store.closeNow()

        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM $T_SESSION", null).use { c -> c.moveToFirst(); assertEquals(2, c.getInt(0)) }
        }
    }
}
