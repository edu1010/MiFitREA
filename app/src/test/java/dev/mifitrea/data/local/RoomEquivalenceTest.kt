package dev.mifitrea.data.local

import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.FIXED_CLOCK
import dev.mifitrea.domain.FetchResult
import dev.mifitrea.domain.InMemoryWorkoutStore
import dev.mifitrea.domain.ScriptedSource
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.StoreTransaction
import dev.mifitrea.domain.SyncEngine
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncReport
import dev.mifitrea.domain.SyncStatus
import dev.mifitrea.domain.WorkoutStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Ejecuta el mismo guion contra InMemoryWorkoutStore (referencia) y RoomWorkoutStore, reabriendo Room entre
 * pasos, y exige informes, sesiones, pendientes y estados idénticos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomEquivalenceTest {

    private lateinit var file: File
    private lateinit var room: RoomWorkoutStore
    private val memory = InMemoryWorkoutStore()

    @Before fun setUp() { file = newDbFile(); room = RoomWorkoutStore.openFile(appContext(), file) }

    @After fun cleanUp() { runCatching { room.close() }; file.deleteDb() }

    private fun reopen() { room.close(); room = RoomWorkoutStore.openFile(appContext(), file) }

    private val a = DemoSessions.t01.asSource(BAND, "a")
    private val b = DemoSessions.t02.asSource(BAND, "b")
    private val c = richSession("c", hrPoints = 6_000, routePoints = 2_500)
    private val bImported = DemoSessions.t02.asSource(IMPORT, "imp-b")
    private val keys = listOf(a.key, b.key, c.key, bImported.key, SessionKey(BAND.id, "nunca-llega"))

    private fun frag(s: dev.mifitrea.domain.WorkoutSession) = DemoSessions.fragments(s)
    private fun page(fs: List<SessionFragment>, cursor: String, more: Boolean): (String?) -> FetchResult = { FetchResult.Page(fs, cursor, more) }

    /** Ejecuta un guion igual sobre ambos almacenes y compara el resultado. */
    private suspend fun step(source: Source, failStoreOnce: Boolean = false, script: () -> MutableList<(String?) -> FetchResult>): SyncReport {
        val m = ScriptedSource(source, script())
        val r = ScriptedSource(source, script())
        if (failStoreOnce) {
            memory.failNextCommit = true
            var armed = true
            room.beforeStateWrite = { if (armed) { armed = false; throw IllegalStateException("fallo simulado") } }
        }
        val rm = SyncEngine(memory, clock = FIXED_CLOCK).sync(m)
        val rr = SyncEngine(room, clock = FIXED_CLOCK).sync(r)
        room.beforeStateWrite = null
        assertEquals(rm, rr)
        assertEquals(m.requested, r.requested)
        assertEquals(m.acknowledged, r.acknowledged)
        reopen()
        assertStoresEqual(memory, room)
        return rm
    }

    private suspend fun assertStoresEqual(expected: WorkoutStore, actual: WorkoutStore) {
        assertEquals(expected.all(), actual.all())
        for (k in keys) {
            assertEquals(expected.get(k), actual.get(k))
            assertEquals(expected.pending(k), actual.pending(k))
        }
        for (id in listOf(BAND.id, IMPORT.id, "demo")) assertEquals(expected.syncState(id), actual.syncState(id))
    }

    @Test fun mismo_guion_mismo_resultado() = runBlocking<Unit> {
        val fa = frag(a); val fb = frag(b)

        // 1 · Fragmentos sueltos antes del resumen y corte de conexión con un resumen sin muestras.
        val r1 = step(BAND) { mutableListOf(page(listOf(fb[2], fb[1]), "c1", true), { FetchResult.Interrupted(listOf(fa[0])) }) }
        assertEquals(SyncStatus.PARTIAL, r1.status)
        assertTrue(memory.pending(b.key).isNotEmpty())

        // 2 · Reanudación: llegan el resumen de b y las muestras de a; todo completo.
        val r2 = step(BAND) { mutableListOf(page(listOf(fb[0], fa[1]), "c2", false)) }
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(listOf(a, b), memory.all())

        // 3 · Repetición idéntica: sin duplicados ni cambios.
        val r3 = step(BAND) { mutableListOf(page(fa + fb, "c3", false)) }
        assertEquals(0, r3.created + r3.updated)

        // 4 · Importación de la misma caminata: se conserva con duplicateOf hacia la lectura directa.
        val r4 = step(IMPORT) { mutableListOf(page(frag(bImported), "i1", false)) }
        assertEquals(SyncStatus.COMPLETED, r4.status)
        assertEquals(b.key, memory.get(bImported.key)!!.duplicateOf)

        // 5 · Fallo de escritura: no avanza el cursor en ninguno de los dos.
        val r5 = step(BAND, failStoreOnce = true) { mutableListOf(page(frag(c), "c4", false)) }
        assertEquals(SyncError.STORE_FAILED, r5.error)

        // 6 · Reintento con sesión larga en dos páginas, una muestra en conflicto y un fragmento ajeno rechazado.
        val fc = frag(c) // 0 resumen, 1 cadencia, 2 pulso, 3 altitud vacía, 4 ruta
        val hr = (fc[2] as SessionFragment.Samples).series
        val altered = SessionFragment.Samples(c.key, hr.copy(points = listOf(hr.points[5].copy(value = -1.0))))
        val r6 = step(BAND) {
            mutableListOf(
                page(listOf(fc[1], fc[4]), "c4", true),
                page(listOf(fc[0], fc[2], fc[3], altered, frag(DemoSessions.t01)[0]), "c5", false),
            )
        }
        assertEquals(SyncError.REJECTED_FRAGMENTS, r6.error)
        assertEquals(1, r6.sampleConflicts.size)

        // 7 · Fragmento anunciado que nunca llega: queda pendiente con el cursor sin avanzar.
        val ghost = SessionKey(BAND.id, "nunca-llega")
        val r7 = step(BAND) { mutableListOf(page(listOf(SessionFragment.Samples(ghost, hr.copy(points = hr.points.take(10)))), "c6", false)) }
        assertEquals(SyncError.INCOMPLETE_SESSIONS, r7.error)
        assertEquals(1, room.pending(ghost).size)

        // 8 · Commit directo con borrado de pendientes y estado, mismas reglas en ambos.
        val tx = StoreTransaction(pending = mapOf(ghost to emptyList()), syncState = memory.syncState(BAND.id)!!.copy(lastError = null))
        memory.commit(tx); room.commit(tx); reopen()
        assertStoresEqual(memory, room)
        assertNotNull(room.get(c.key))
        // El ensamblador ordena las series por tipo; el resto de c llega intacto.
        assertEquals(c.copy(samples = c.samples.sortedBy { it.type.ordinal }), room.get(c.key))
    }
}
