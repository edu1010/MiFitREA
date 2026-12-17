package dev.mifitrea.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/** Almacén que registra cada transacción aplicada y falla, sin aplicar nada, las que cumplan [failWhen]. */
private class RecordingStore(
    val inner: InMemoryWorkoutStore = InMemoryWorkoutStore(),
    var failWhen: (StoreTransaction) -> Boolean = { false },
) : WorkoutStore by inner {
    val applied = mutableListOf<StoreTransaction>()
    override suspend fun commit(tx: StoreTransaction) {
        if (failWhen(tx)) throw IllegalStateException("fallo simulado de escritura")
        inner.commit(tx); applied += tx
    }
}

/**
 * Consistencia ante cortes y fallos: pendientes entre páginas y sincronizaciones, confirmación pendiente
 * persistida antes de acknowledge, fallo de la escritura final y separación de la demo. Datos sintéticos.
 */
class SyncRecoveryTest {
    private val band = Source("band10-ble", Provenance.DIRECT)
    private val other = Source("import-file", Provenance.IMPORTED, intermediary = "archivo")
    private val walk = DemoSessions.t02.copy(key = SessionKey(band.id, "w-1"), source = band)
    private val fw = DemoSessions.fragments(walk) // 0 resumen, 1 pulso, 2 ruta

    private fun page(fs: List<SessionFragment>, cursor: String, more: Boolean): (String?) -> FetchResult = { FetchResult.Page(fs, cursor, more) }
    private fun src(vararg steps: (String?) -> FetchResult) = ScriptedSource(band, steps.toMutableList())

    // ---------- pendientes de páginas o sincronizaciones anteriores ----------

    @Test fun fragmento_sin_resumen_de_pagina_anterior_no_termina_en_exito_con_pagina_final_vacia() {
        val store = InMemoryWorkoutStore()
        val s = src(page(listOf(fw[1], fw[2]), "c1", true), page(emptyList(), "c2", false))
        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(s) }
        assertEquals(SyncStatus.PARTIAL, r.status)
        assertEquals(SyncError.INCOMPLETE_SESSIONS, r.error)
        assertEquals(setOf(walk.key), r.partial)
        assertEquals("c1", r.confirmedCursor)
        val st = runSync { store.syncState(band.id) }!!
        assertEquals("c1", st.confirmedCursor) // la página final se releerá
        assertNull(st.lastCompletedAt)
        assertEquals(SyncError.INCOMPLETE_SESSIONS, st.lastError)
        assertEquals(listOf("c1"), s.acknowledged)
    }

    @Test fun fragmento_sin_resumen_de_otra_sincronizacion_bloquea_hasta_recibir_el_resumen() {
        val store = InMemoryWorkoutStore()
        // 1 · Corte tras recibir sólo muestras y ruta.
        val r1 = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(src({ FetchResult.Interrupted(listOf(fw[1], fw[2])) })) }
        assertEquals(SyncStatus.PARTIAL, r1.status)
        assertEquals(setOf(walk.key), r1.partial)
        assertEquals(setOf(walk.key), runSync { store.pendingKeys(band.id) })

        // 2 · Otro motor (reinicio): la página final llega vacía. No puede declararse completada.
        val r2 = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(src(page(emptyList(), "c1", false))) }
        assertEquals(SyncStatus.PARTIAL, r2.status)
        assertEquals(SyncError.INCOMPLETE_SESSIONS, r2.error)
        assertEquals(setOf(walk.key), r2.partial)
        assertNull(runSync { store.syncState(band.id) }!!.confirmedCursor)
        assertNull(runSync { store.syncState(band.id) }!!.lastCompletedAt)

        // 3 · Llega el resumen: se consumen los pendientes y la sesión queda completa.
        val r3 = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(src(page(listOf(fw[0]), "c1", false))) }
        assertEquals(SyncStatus.COMPLETED, r3.status)
        assertTrue(r3.partial.isEmpty())
        assertEquals(walk, runSync { store.get(walk.key) })
        assertTrue(runSync { store.pendingKeys(band.id) }.isEmpty())
        assertEquals(FIXED_CLOCK.instant(), runSync { store.syncState(band.id) }!!.lastCompletedAt)
    }

    @Test fun pendientes_de_otra_fuente_no_se_mezclan() {
        val store = InMemoryWorkoutStore()
        val foreignKey = SessionKey(other.id, "w-1") // mismo externalId, otra fuente
        val foreign = SessionFragment.Samples(foreignKey, (fw[1] as SessionFragment.Samples).series)
        runSync { store.commit(StoreTransaction(pending = mapOf(foreignKey to listOf(foreign)))) }
        assertTrue(runSync { store.pendingKeys(band.id) }.isEmpty())
        assertEquals(setOf(foreignKey), runSync { store.pendingKeys(other.id) })

        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(src(page(fw, "c1", false))) }
        assertEquals(SyncStatus.COMPLETED, r.status)
        assertTrue(r.partial.isEmpty())
        assertEquals(walk, runSync { store.get(walk.key) }) // el pendiente ajeno no se aplica a esta sesión
        assertEquals(listOf(foreign), runSync { store.pending(foreignKey) })
    }

    // ---------- confirmación pendiente ----------

    @Test fun la_confirmacion_pendiente_se_guarda_con_los_datos_antes_de_acknowledge() {
        val store = RecordingStore()
        val s = src(page(fw, "c1", true), page(emptyList(), "c2", false))
        var seenAtAck: SyncState? = null
        val probe = object : WorkoutSource by s {
            override suspend fun acknowledge(cursor: String) {
                if (seenAtAck == null) seenAtAck = store.inner.syncState(band.id)
                s.acknowledge(cursor)
            }
        }
        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(probe) }
        assertEquals(SyncStatus.COMPLETED, r.status)
        val dataTx = store.applied.first { it.upserts.isNotEmpty() }
        val dataState = dataTx.syncState!!
        assertEquals("c1", dataState.confirmedCursor)
        assertEquals("c1", dataState.unacknowledgedCursor) // misma transacción que los datos
        assertEquals("c1", seenAtAck!!.unacknowledgedCursor)        // ya persistido al confirmar
        val end = runSync { store.syncState(band.id) }!!
        assertEquals("c2", end.confirmedCursor)
        assertNull(end.unacknowledgedCursor)
        assertNotNull(end.lastCompletedAt)
    }

    @Test fun cancelacion_durante_acknowledge_conserva_el_reintento() {
        val store = InMemoryWorkoutStore()
        val s = src(page(fw, "c1", false))
        val cancelling = object : WorkoutSource by s {
            override suspend fun acknowledge(cursor: String) { throw CancellationException("cancelado") }
        }
        try { runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(cancelling) }; fail("debía propagarse") } catch (_: CancellationException) {}
        val st = runSync { store.syncState(band.id) }!!
        assertEquals("c1", st.confirmedCursor)
        assertEquals("c1", st.unacknowledgedCursor)
        assertNull(st.lastCompletedAt)
        assertEquals(walk, runSync { store.get(walk.key) })

        // Reinicio: se confirma primero lo pendiente y después se relee desde c1 sin duplicar.
        val again = src(page(emptyList(), "c1", false))
        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(again) }
        assertEquals(SyncStatus.COMPLETED, r.status)
        assertEquals(listOf("c1", "c1"), again.acknowledged) // reintento + página: acknowledge idempotente
        assertEquals(listOf<String?>("c1"), again.requested)
        assertNull(runSync { store.syncState(band.id) }!!.unacknowledgedCursor)
        assertEquals(1, runSync { store.all() }.size)
    }

    @Test fun cancelacion_entre_paginas_tras_confirmar_no_pierde_datos_ni_repite_lectura() {
        val store = InMemoryWorkoutStore()
        val s = src(page(fw, "c1", true), { throw CancellationException("cancelado") })
        try { runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(s) }; fail("debía propagarse") } catch (_: CancellationException) {}
        assertEquals(listOf("c1"), s.acknowledged)
        // La marca no se limpió (no hubo otra escritura): el siguiente intento la reconfirma.
        assertEquals("c1", runSync { store.syncState(band.id) }!!.unacknowledgedCursor)
        val again = src(page(emptyList(), "c2", false))
        assertEquals(SyncStatus.COMPLETED, runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(again) }.status)
        assertEquals(listOf<String?>("c1"), again.requested)
        assertEquals(listOf("c1", "c2"), again.acknowledged)
    }

    // ---------- escritura final ----------

    @Test fun fallo_al_guardar_lastCompletedAt_no_comunica_exito_y_el_reintento_completa() {
        val store = RecordingStore(failWhen = { it.syncState?.lastCompletedAt != null })
        val s = src(page(fw, "c1", false))
        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(s) }
        assertNotEquals(SyncStatus.COMPLETED, r.status)
        assertEquals(SyncStatus.PARTIAL, r.status)
        assertEquals(SyncError.STORE_FAILED, r.error)
        assertEquals("c1", r.confirmedCursor)
        assertEquals(1, r.created)
        val st = runSync { store.syncState(band.id) }!!
        assertNull(st.lastCompletedAt)
        assertEquals(SyncError.STORE_FAILED, st.lastError)
        assertEquals("c1", st.confirmedCursor)
        assertNull(st.unacknowledgedCursor) // el registro del error limpió la marca: ya estaba confirmado
        assertEquals(walk, runSync { store.get(walk.key) })

        store.failWhen = { false }
        val again = src(page(fw, "c1", false)) // el dispositivo reenvía: se absorbe sin duplicar
        val r2 = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(again) }
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(0, r2.created + r2.updated)
        assertEquals(listOf("c1"), again.acknowledged)
        val end = runSync { store.syncState(band.id) }!!
        assertEquals(FIXED_CLOCK.instant(), end.lastCompletedAt)
        assertNull(end.lastError); assertNull(end.unacknowledgedCursor)
        assertEquals(1, runSync { store.all() }.size)
    }

    @Test fun si_tampoco_se_registra_el_error_la_confirmacion_se_repite_al_reintentar() {
        // Fallan todas las escrituras sólo de estado: la final y la del código de error.
        val store = RecordingStore(failWhen = { it.upserts.isEmpty() && it.pending.isEmpty() })
        val r = runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(src(page(fw, "c1", false))) }
        assertEquals(SyncStatus.PARTIAL, r.status)
        assertEquals(SyncError.STORE_FAILED, r.error)
        val st = runSync { store.syncState(band.id) }!!
        assertNull(st.lastCompletedAt)
        assertEquals("c1", st.unacknowledgedCursor) // quedó la marca de la transacción de datos

        store.failWhen = { false }
        val again = src(page(emptyList(), "c1", false))
        assertEquals(SyncStatus.COMPLETED, runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(again) }.status)
        assertEquals(listOf("c1", "c1"), again.acknowledged) // mismo cursor dos veces: acknowledge idempotente
        assertNull(runSync { store.syncState(band.id) }!!.unacknowledgedCursor)
        assertEquals(1, runSync { store.all() }.size)
    }

    // ---------- demo separada de las sesiones reales ----------

    @Test fun demo_no_se_enlaza_ni_entra_en_conflicto_con_sesiones_reales() {
        val matcher = CrossSourceMatcher()
        val real = DemoSessions.t02.copy(key = SessionKey(band.id, "real-1"), source = band)
        assertEquals(CrossSourceMatcher.Verdict.DISTINCT, matcher.compare(DemoSessions.t02, real))
        assertEquals(CrossSourceMatcher.Verdict.DISTINCT, matcher.compare(real, DemoSessions.t02))
        // Sesión real mínima desplazada 10 min (sin vueltas ni muestras que salgan del intervalo): solapa un 78 %.
        val shifted = session(other, "real-2", Sport.OUTDOOR_WALK,
            DemoSessions.t02.interval.start.plusSeconds(600), DemoSessions.t02.interval.end.plusSeconds(600), 3200.0)
        assertEquals(CrossSourceMatcher.Verdict.CONFLICT, matcher.compare(real, shifted)) // entre reales sí se informa
        assertEquals(CrossSourceMatcher.Verdict.DISTINCT, matcher.compare(DemoSessions.t02, shifted))
        // Entre fuentes reales las reglas no cambian.
        val imported = real.copy(key = SessionKey(other.id, "i-1"), source = other)
        assertEquals(CrossSourceMatcher.Verdict.SAME, matcher.compare(real, imported))

        val store = InMemoryWorkoutStore()
        val engine = SyncEngine(store, clock = FIXED_CLOCK)
        runSync { engine.sync(DemoWorkoutSource()) }
        val r = runSync { engine.sync(src(page(DemoSessions.fragments(real), "c1", false))) }
        assertEquals(SyncStatus.COMPLETED, r.status)
        assertTrue(r.crossSourceConflicts.isEmpty())
        val all = runSync { store.all() }
        assertEquals(3, all.size)
        assertTrue(all.all { it.isCanonical })
        assertEquals(real, runSync { store.get(real.key) })
    }

    @Test fun enlace_heredado_entre_demo_y_real_se_corrige_al_sincronizar() {
        val store = InMemoryWorkoutStore()
        val real = DemoSessions.t02.copy(key = SessionKey(band.id, "real-1"), source = band)
        // Estado previo con un enlace demo→real como el que producía la regla anterior.
        runSync { store.commit(StoreTransaction(upserts = listOf(real, DemoSessions.t02.copy(duplicateOf = real.key)))) }
        runSync { SyncEngine(store, clock = FIXED_CLOCK).sync(DemoWorkoutSource()) }
        assertTrue(runSync { store.all() }.all { it.isCanonical })
    }
}
