package dev.mifitrea.data.local

import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.DemoWorkoutSource
import dev.mifitrea.domain.FIXED_CLOCK
import dev.mifitrea.domain.FetchResult
import dev.mifitrea.domain.ScriptedSource
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.StoreTransaction
import dev.mifitrea.domain.SyncEngine
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncStatus
import dev.mifitrea.domain.WorkoutSource
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Reanudación tras cerrar y reabrir la base Room: pendientes de sincronizaciones anteriores, confirmación
 * pendiente tras una cancelación y fallo de la escritura final. Datos sintéticos.
 */
// Nombres de método cortos: Robolectric los incluye en la ruta temporal de la base y en Windows la ruta
// completa (con -wal) debe quedar por debajo de 260 caracteres.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSyncRecoveryTest {

    private val files = mutableListOf<File>()
    private val open = mutableListOf<RoomWorkoutStore>()

    private fun newFile() = newDbFile().also { files += it }
    private fun openOn(file: File) = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
    private fun RoomWorkoutStore.closeNow() { close(); open -= this }

    @After fun cleanUp() {
        open.forEach { runCatching { it.close() } }
        files.forEach { it.deleteDb() }
    }

    private val walk = DemoSessions.t02.asSource(BAND, "w-1")
    private val fw = DemoSessions.fragments(walk) // 0 resumen, 1 pulso, 2 ruta

    private fun page(fs: List<SessionFragment>, cursor: String, more: Boolean): (String?) -> FetchResult = { FetchResult.Page(fs, cursor, more) }
    private fun src(vararg steps: (String?) -> FetchResult) = ScriptedSource(BAND, steps.toMutableList())

    @Test fun pendingKeys_por_fuente() = runBlocking<Unit> {
        val file = newFile()
        val mine = SessionKey(BAND.id, "w-1")
        val theirs = SessionKey(IMPORT.id, "w-1")
        openOn(file).apply {
            commit(StoreTransaction(pending = mapOf(
                mine to listOf(fw[1], fw[2]),
                theirs to listOf(SessionFragment.Samples(theirs, (fw[1] as SessionFragment.Samples).series)),
            )))
            closeNow()
        }
        val store = openOn(file)
        assertEquals(setOf(mine), store.pendingKeys(BAND.id))
        assertEquals(setOf(theirs), store.pendingKeys(IMPORT.id))
        assertTrue(store.pendingKeys("sin-datos").isEmpty())
        store.commit(StoreTransaction(pending = mapOf(mine to emptyList())))
        assertTrue(store.pendingKeys(BAND.id).isEmpty())
        assertEquals(setOf(theirs), store.pendingKeys(IMPORT.id))
    }

    @Test fun pendiente_previo_bloquea() = runBlocking<Unit> {
        val file = newFile()
        val first = openOn(file)
        val r1 = SyncEngine(first, clock = FIXED_CLOCK).sync(src(page(listOf(fw[1], fw[2]), "c1", true), { FetchResult.Interrupted(emptyList()) }))
        assertEquals(SyncStatus.PARTIAL, r1.status)
        assertEquals(setOf(walk.key), r1.partial)
        first.closeNow()

        // Reapertura: la página final llega vacía. Antes se declaraba completada.
        val second = openOn(file)
        val r2 = SyncEngine(second, clock = FIXED_CLOCK).sync(src(page(emptyList(), "c2", false)))
        assertEquals(SyncStatus.PARTIAL, r2.status)
        assertEquals(SyncError.INCOMPLETE_SESSIONS, r2.error)
        assertEquals(setOf(walk.key), r2.partial)
        assertEquals("c1", second.syncState(BAND.id)!!.confirmedCursor)
        assertNull(second.syncState(BAND.id)!!.lastCompletedAt)
        second.closeNow()

        val third = openOn(file)
        val again = src(page(listOf(fw[0]), "c2", false))
        val r3 = SyncEngine(third, clock = FIXED_CLOCK).sync(again)
        assertEquals(listOf<String?>("c1"), again.requested)
        assertEquals(SyncStatus.COMPLETED, r3.status)
        assertEquals(walk, third.get(walk.key))
        assertTrue(third.pendingKeys(BAND.id).isEmpty())
        assertEquals(0, third.rowCounts()[T_PENDING_CHUNK])
        assertEquals(FIXED_CLOCK.instant(), third.syncState(BAND.id)!!.lastCompletedAt)
    }

    @Test fun ack_cancelado_reintenta() = runBlocking<Unit> {
        val file = newFile()
        val first = openOn(file)
        val s = src(page(fw, "c1", false))
        val cancelling = object : WorkoutSource by s {
            override suspend fun acknowledge(cursor: String) { throw CancellationException("cierre") }
        }
        try { SyncEngine(first, clock = FIXED_CLOCK).sync(cancelling); fail("debía propagarse") } catch (_: CancellationException) {}
        first.closeNow()

        val second = openOn(file)
        val st = second.syncState(BAND.id)!!
        assertEquals("c1", st.confirmedCursor)
        assertEquals("c1", st.unacknowledgedCursor)
        assertNull(st.lastCompletedAt)
        assertEquals(walk, second.get(walk.key))

        val again = src(page(emptyList(), "c1", false))
        val r = SyncEngine(second, clock = FIXED_CLOCK).sync(again)
        assertEquals(SyncStatus.COMPLETED, r.status)
        assertEquals(listOf("c1", "c1"), again.acknowledged)
        second.closeNow()

        val third = openOn(file)
        assertNull(third.syncState(BAND.id)!!.unacknowledgedCursor)
        assertEquals(listOf(walk), third.all())
    }

    @Test fun fallo_final_no_es_exito() = runBlocking<Unit> {
        val file = newFile()
        val first = openOn(file)
        var commits = 0
        first.beforeStateWrite = { if (++commits == 2) throw IllegalStateException("disco lleno simulado") } // 1 datos, 2 final
        val r1 = SyncEngine(first, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        first.beforeStateWrite = null
        assertEquals(SyncStatus.PARTIAL, r1.status)
        assertEquals(SyncError.STORE_FAILED, r1.error)
        assertEquals(2, r1.created)
        first.closeNow()

        val second = openOn(file)
        val st = second.syncState(DemoSessions.SOURCE.id)!!
        assertEquals("demo-v1", st.confirmedCursor)
        assertNull(st.lastCompletedAt)
        assertEquals(SyncError.STORE_FAILED, st.lastError)
        assertEquals(DemoSessions.all, second.all())

        val r2 = SyncEngine(second, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        assertEquals(SyncStatus.COMPLETED, r2.status)
        assertEquals(0, r2.created + r2.updated)
        assertEquals(FIXED_CLOCK.instant(), second.syncState(DemoSessions.SOURCE.id)!!.lastCompletedAt)
        assertEquals(DemoSessions.all, second.all())
    }

    @Test fun demo_y_real_separadas() = runBlocking<Unit> {
        val file = newFile()
        val store = openOn(file)
        val real = DemoSessions.t02.asSource(BAND, "real-1")
        SyncEngine(store, clock = FIXED_CLOCK).sync(DemoWorkoutSource())
        val r = SyncEngine(store, clock = FIXED_CLOCK).sync(src(page(DemoSessions.fragments(real), "c1", false)))
        assertTrue(r.crossSourceConflicts.isEmpty())
        store.closeNow()
        val reopened = openOn(file)
        assertTrue(reopened.all().all { it.isCanonical })
        assertEquals(real, reopened.get(real.key))
    }
}
