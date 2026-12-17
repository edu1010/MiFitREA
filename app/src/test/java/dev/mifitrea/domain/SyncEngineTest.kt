package dev.mifitrea.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import kotlin.coroutines.cancellation.CancellationException

class SyncEngineTest {
    private val store = InMemoryWorkoutStore()
    private val engine = SyncEngine(store, clock = FIXED_CLOCK)
    private val band = Source("band10-ble", Provenance.DIRECT)

    private fun page(fs: List<SessionFragment>, cursor: String, more: Boolean): (String?) -> FetchResult = { FetchResult.Page(fs, cursor, more) }
    private fun asBand(s: WorkoutSession, id: String = s.key.externalId) = s.copy(key = SessionKey(band.id, id), source = band)

    // ---------- T03 ----------

    @Test fun t03_fragmentos_segmentados_y_desordenados_forman_una_sesion_sin_doble_conteo() {
        val ref = asBand(DemoSessions.t02)
        val f = DemoSessions.fragments(ref)
        val summary = f[0]; val hr = (f[1] as SessionFragment.Samples).series; val route = f[2]
        val half = hr.points.size / 2
        val hrA = SessionFragment.Samples(ref.key, hr.copy(points = hr.points.take(half + 3)))
        val hrB = SessionFragment.Samples(ref.key, hr.copy(points = hr.points.drop(half)))
        val src = ScriptedSource(band, mutableListOf(
            page(listOf(route, hrA), "c1", true),       // llegan antes que el resumen
            page(listOf(summary, hrB, hrA), "c2", false), // reenvío solapado
        ))
        val r = runSync { engine.sync(src) }
        assertEquals(SyncStatus.COMPLETED, r.status)
        val s = runSync { store.get(ref.key) }!!
        assertEquals(ref, s)
        assertEquals(3200.0, s.totals.distanceM!!, 0.0)
        assertEquals(150.0, s.totals.energy.activeKcal!!, 0.0)
        assertEquals(210.0, s.totals.energy.totalKcal!!, 0.0)
        assertEquals(hr.points.size, s.series(SampleType.HEART_RATE)!!.points.size)
        assertEquals(hr.gaps(), s.series(SampleType.HEART_RATE)!!.gaps())
        assertTrue(runSync { store.pending(ref.key) }.isEmpty())
        assertEquals(1, runSync { store.all() }.size)
    }

    @Test fun t03_muestra_repetida_con_otro_valor_se_conserva_y_se_notifica() {
        val ref = asBand(DemoSessions.t01)
        val hr = ref.series(SampleType.HEART_RATE)!!
        val altered = SessionFragment.Samples(ref.key, hr.copy(points = listOf(hr.points[0].copy(value = 999.0))))
        val src = ScriptedSource(band, mutableListOf(page(DemoSessions.fragments(ref) + altered, "c1", false)))
        val r = runSync { engine.sync(src) }
        assertEquals(1, r.sampleConflicts.size)
        assertEquals(hr.points[0], runSync { store.get(ref.key) }!!.series(SampleType.HEART_RATE)!!.points[0])
    }

    // ---------- T04 ----------

    @Test fun t04_corte_bluetooth_guarda_parcial_sin_avanzar_y_el_reintento_completa() {
        val a = asBand(DemoSessions.t01); val b = asBand(DemoSessions.t02)
        val fb = DemoSessions.fragments(b)
        val src = ScriptedSource(band, mutableListOf(
            page(DemoSessions.fragments(a), "c1", true),
            { FetchResult.Interrupted(listOf(fb[0])) },
        ))
        val r1 = runSync { engine.sync(src) }
        assertEquals(SyncStatus.PARTIAL, r1.status)
        assertEquals(SyncError.CONNECTION_LOST, r1.error)
        assertEquals("c1", r1.confirmedCursor)
        assertEquals(listOf("c1"), src.acknowledged)
        val st = runSync { store.syncState(band.id) }!!
        assertEquals("c1", st.confirmedCursor)
        assertNull(st.lastCompletedAt)
        assertEquals(Completeness.COMPLETE, runSync { store.get(a.key) }!!.completeness)
        assertEquals(Completeness.PARTIAL, runSync { store.get(b.key) }!!.completeness)

        // Reintento desde el punto seguro (c1) con otra instancia del motor: simula reinicio del proceso.
        val retry = ScriptedSource(band, mutableListOf(page(fb, "c2", false)))
        val r2 = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(retry) }
        assertEquals(listOf<String?>("c1"), retry.requested)
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(b, runSync { store.get(b.key) })
        assertEquals(2, runSync { store.all() }.size)
        assertEquals(FIXED_CLOCK.instant(), runSync { store.syncState(band.id) }!!.lastCompletedAt)
    }

    @Test fun t04_fallo_de_escritura_no_avanza_cursor_ni_confirma() {
        val src = ScriptedSource(band, mutableListOf(page(DemoSessions.fragments(asBand(DemoSessions.t01)), "c1", false)))
        store.failNextCommit = true
        val r = runSync { engine.sync(src) }
        assertEquals(SyncStatus.FAILED, r.status)
        assertEquals(SyncError.STORE_FAILED, r.error)
        assertTrue(src.acknowledged.isEmpty())
        assertNull(runSync { store.syncState(band.id) }?.confirmedCursor)
        assertTrue(runSync { store.all() }.isEmpty())
    }

    @Test fun t04_fallo_de_lectura_guarda_solo_un_codigo() {
        val src = ScriptedSource(band, mutableListOf({ _ -> throw IllegalStateException("MAC 00:11:22 datos privados") }))
        val r = runSync { engine.sync(src) }
        assertEquals(SyncStatus.FAILED, r.status)
        assertEquals(SyncError.FETCH_FAILED, runSync { store.syncState(band.id) }!!.lastError)
        assertFalse(r.toString().contains("MAC"))
        assertFalse(runSync { store.syncState(band.id) }.toString().contains("MAC"))
    }

    @Test fun fallo_de_acknowledge_tras_commit_se_reintenta_antes_de_leer() {
        val a = asBand(DemoSessions.t01)
        val src = ScriptedSource(band, mutableListOf(page(DemoSessions.fragments(a), "c1", false)))
        src.failAcks = 1
        val r1 = runSync { engine.sync(src) }
        assertEquals(SyncStatus.PARTIAL, r1.status)
        assertEquals(SyncError.ACK_FAILED, r1.error)
        val st = runSync { store.syncState(band.id) }!!
        assertEquals("c1", st.confirmedCursor)       // los datos ya están guardados
        assertEquals("c1", st.unacknowledgedCursor) // la confirmación queda pendiente
        assertNull(st.lastCompletedAt)
        assertNotNull(runSync { store.get(a.key) })

        src.failAcks = 1 // sigue fallando: no se lee nada nuevo
        assertEquals(SyncError.ACK_FAILED, runSync { engine.sync(src) }.error)
        assertEquals(1, src.requested.size)

        src.script.add(page(emptyList(), "c1", false))
        val r3 = runSync { engine.sync(src) }
        assertEquals(SyncStatus.COMPLETED, r3.status)
        assertEquals(listOf("c1", "c1"), src.acknowledged)
        assertNull(runSync { store.syncState(band.id) }!!.unacknowledgedCursor)
    }

    @Test fun fragmentos_rechazados_no_avanzan_cursor_pero_guardan_lo_valido() {
        val a = asBand(DemoSessions.t01)
        val outside = SessionFragment.Samples(a.key, SampleSeries(SampleType.CADENCE, null, listOf(Sample(a.interval.end.plusSeconds(3600), 80.0))))
        val foreign = DemoSessions.fragments(DemoSessions.t02)[0]
        val src = ScriptedSource(band, mutableListOf(page(DemoSessions.fragments(a) + outside + foreign, "c1", false)))
        val r = runSync { engine.sync(src) }
        assertEquals(SyncStatus.PARTIAL, r.status)
        assertEquals(SyncError.REJECTED_FRAGMENTS, r.error)
        assertEquals(setOf(RejectCause.INVALID, RejectCause.FOREIGN_SOURCE), r.rejected.map { it.cause }.toSet())
        assertNull(runSync { store.syncState(band.id) }!!.confirmedCursor)
        assertTrue(src.acknowledged.isEmpty())
        assertEquals(a, runSync { store.get(a.key) })
    }

    @Test fun sesion_incompleta_al_final_no_avanza_cursor() {
        val b = asBand(DemoSessions.t02)
        val src = ScriptedSource(band, mutableListOf(page(DemoSessions.fragments(b).take(2), "c1", false))) // falta la ruta anunciada
        val r = runSync { engine.sync(src) }
        assertEquals(SyncStatus.PARTIAL, r.status)
        assertEquals(SyncError.INCOMPLETE_SESSIONS, r.error)
        assertEquals(setOf(b.key), r.partial)
        assertNull(runSync { store.syncState(band.id) }!!.confirmedCursor)
    }

    @Test fun cursor_que_no_avanza_con_hasMore_detiene_el_bucle() {
        val src = ScriptedSource(band, mutableListOf(page(emptyList(), "c1", true), page(emptyList(), "c1", true), page(emptyList(), "c1", true)))
        val r = runSync { engine.sync(src) }
        assertEquals(SyncError.CURSOR_STALLED, r.error)
        assertEquals(2, src.requested.size)
    }

    @Test fun limite_de_paginas() {
        var n = 0
        val endless = object : WorkoutSource {
            override val source = band
            override suspend fun fetch(after: String?) = FetchResult.Page(emptyList(), "p${n++}", true)
        }
        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK, maxPages = 5).sync(endless) }
        assertEquals(SyncError.TOO_MANY_PAGES, r.error)
        assertEquals(5, n)
    }

    @Test fun cancelacion_se_propaga() {
        val src = ScriptedSource(band, mutableListOf({ _ -> throw CancellationException("cancelado") }))
        try { runSync { engine.sync(src) }; fail("debía propagarse") } catch (_: CancellationException) {}
        val ack = ScriptedSource(band, mutableListOf(page(DemoSessions.fragments(asBand(DemoSessions.t01)), "c1", false)))
        val cancelling = object : WorkoutSource by ack {
            override suspend fun acknowledge(cursor: String) { throw CancellationException("cancelado") }
        }
        try { runSync { engine.sync(cancelling) }; fail("debía propagarse") } catch (_: CancellationException) {}
    }

    // ---------- T05 ----------

    @Test fun t05_segunda_sincronizacion_y_reinicio_no_duplican() {
        val r1 = runSync { engine.sync(DemoWorkoutSource()) }
        assertEquals(2, r1.created)
        val commits = store.commits
        val r2 = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(DemoWorkoutSource()) }
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(0, r2.created); assertEquals(0, r2.updated); assertEquals(2, r2.unchanged)
        assertEquals(DemoSessions.all.toSet(), runSync { store.all() }.toSet())
        assertTrue(store.commits > commits)
    }

    @Test fun t05_importada_coincidente_con_directa_conserva_ambas_y_no_suma() {
        val imported = Source("import-file", Provenance.IMPORTED, intermediary = "archivo")
        val start = madrid("2026-11-14T10:00:00"); val end = madrid("2026-11-14T10:45:00")
        val direct = session(band, "d-1", Sport.OUTDOOR_WALK, start, end, 3200.0)
        val copy = session(imported, "i-77", Sport.OUTDOOR_WALK, start.plusSeconds(20), end.minusSeconds(30), 3190.0)
        fun src(s: WorkoutSession, c: String) = ScriptedSource(s.source, mutableListOf(page(listOf(summaryOf(s)), c, false)))

        // Llega primero la importada y después la directa: el resultado no depende del orden.
        runSync { engine.sync(src(copy, "i1")) }
        runSync { engine.sync(src(direct, "d1")) }
        runSync { engine.sync(src(copy, "i2")) }
        val all = runSync { store.all() }
        assertEquals(2, all.size)
        assertEquals(direct.key, all.single { it.key == copy.key }.duplicateOf)
        val canonical = all.filter { it.isCanonical }
        assertEquals(listOf(direct.key), canonical.map { it.key })
        assertEquals(3200.0, canonical.sumOf { it.totals.distanceM ?: 0.0 }, 0.0)
        assertEquals(1, all.byLocalDay().values.flatten().size)
    }

    // ---------- T06 ----------

    @Test fun t06_dos_entrenamientos_parecidos_se_conservan() {
        val a = session(band, "a", Sport.OUTDOOR_WALK, madrid("2026-11-15T10:00:00"), madrid("2026-11-15T10:30:00"), 2000.0)
        val b = session(band, "b", Sport.OUTDOOR_WALK, madrid("2026-11-15T10:31:00"), madrid("2026-11-15T11:01:00"), 2000.0)
        val other = Source("import-file", Provenance.IMPORTED, "archivo")
        val c = session(other, "c", Sport.OUTDOOR_WALK, madrid("2026-11-15T10:40:00"), madrid("2026-11-15T11:10:00"), 2000.0)
        runSync { engine.sync(ScriptedSource(band, mutableListOf(page(listOf(summaryOf(a), summaryOf(b)), "c1", false)))) }
        val r = runSync { engine.sync(ScriptedSource(other, mutableListOf(page(listOf(summaryOf(c)), "x1", false)))) }
        assertEquals(3, runSync { store.all() }.count { it.isCanonical })
        assertEquals(1, r.crossSourceConflicts.size) // b y c se solapan 70 %: se informa, no se fusiona
    }

    @Test fun t06_sesion_que_cruza_medianoche_sincronizada_una_vez() {
        val n = session(band, "noche", Sport.INDOOR_RUN, madrid("2026-11-20T23:40:00"), madrid("2026-11-21T00:25:00"))
        repeat(2) { i -> runSync { engine.sync(ScriptedSource(band, mutableListOf(page(listOf(summaryOf(n)), "n$i", false)))) } }
        val days = runSync { store.all() }.byLocalDay()
        assertEquals(1, days.size)
        assertEquals(Duration.ofMinutes(45), days.values.single().single().elapsed)
    }
}

