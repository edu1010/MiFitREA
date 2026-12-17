package dev.mifitrea.ui.importflow

import androidx.lifecycle.ViewModelStore
import dev.mifitrea.data.healthconnect.ALL_PERMISSIONS
import dev.mifitrea.data.healthconnect.HcAssociatedRecords
import dev.mifitrea.data.healthconnect.HcExerciseSession
import dev.mifitrea.data.healthconnect.HcExerciseTypes
import dev.mifitrea.data.healthconnect.HcMetric
import dev.mifitrea.data.healthconnect.HcPage
import dev.mifitrea.data.healthconnect.HcPermission
import dev.mifitrea.data.healthconnect.HcPermissionRevokedException
import dev.mifitrea.data.healthconnect.HcRouteResult
import dev.mifitrea.data.healthconnect.HealthRecordsGateway
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.OTHER_APP
import dev.mifitrea.data.healthconnect.at
import dev.mifitrea.data.healthconnect.session
import dev.mifitrea.data.local.ImportCommitStatus
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.data.local.appContext
import dev.mifitrea.data.local.deleteDb
import dev.mifitrea.data.local.newDbFile
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.TimeInterval
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/*
 * Pruebas complementarias del controlador de importación B1 (Health Connect → vista previa → Room).
 * Todos los datos son inventados: pasarela simulada en memoria y base Room temporal en el sandbox de Robolectric.
 * Sin permisos reales, plataforma, red ni registros personales.
 */

/** Fecha ficticia: un día después de las sesiones sintéticas de los ayudantes de prueba. */
private val NOW: Instant = at(24 * 60)
private val CLOCK: Clock = Clock.fixed(NOW, ZoneId.of("Europe/Madrid"))
private const val SECRET = "/data/user/0/secreto-ficticio"

/** Pasarela simulada controlable por llamada. Cada lectura de la vista previa es una única página. */
private class ScriptedGateway : HealthRecordsGateway {
    @Volatile var granted: Set<HcPermission> = ALL_PERMISSIONS
    @Volatile var grantedFailure: Exception? = null
    @Volatile var readFailure: Exception? = null
    /** Sesiones por número de lectura; si falta la entrada se usa [sessions]. */
    val byCall = mutableMapOf<Int, List<HcExerciseSession>>()
    @Volatile var sessions: List<HcExerciseSession> = emptyList()
    /** Espera cooperativa (cancelable) dentro de una lectura concreta. */
    val holds = mutableMapOf<Int, CompletableDeferred<Unit>>()
    /** Espera no cooperativa: el hilo ignora la cancelación, como una API bloqueante. */
    val blocks = mutableMapOf<Int, CountDownLatch>()

    val grantedCalls = AtomicInteger()
    val readCalls = AtomicInteger()
    val routeRequests = AtomicInteger()
    val windows = CopyOnWriteArrayList<TimeInterval>()
    val entered = CopyOnWriteArrayList<CompletableDeferred<Unit>>().apply { repeat(8) { add(CompletableDeferred()) } }
    val cancelled = CompletableDeferred<Unit>()
    val finished = CopyOnWriteArrayList<CompletableDeferred<Unit>>().apply { repeat(8) { add(CompletableDeferred()) } }

    override suspend fun grantedPermissions(): Set<HcPermission> {
        grantedCalls.incrementAndGet()
        grantedFailure?.let { throw it }
        return granted
    }

    override suspend fun readSessions(window: TimeInterval, pageToken: String?): HcPage<HcExerciseSession> {
        val call = readCalls.getAndIncrement()
        windows += window
        entered[call].complete(Unit)
        try {
            holds[call]?.await()
        } catch (e: CancellationException) {
            cancelled.complete(Unit)
            throw e
        }
        blocks[call]?.await(5, TimeUnit.SECONDS)
        readFailure?.let { throw it }
        return HcPage(byCall[call] ?: sessions, null).also { finished[call].complete(Unit) }
    }

    override suspend fun readAssociated(interval: TimeInterval, origin: String, metrics: Set<HcMetric>) =
        HcAssociatedRecords()

    override suspend fun requestRoute(sessionId: String): HcRouteResult {
        routeRequests.incrementAndGet()
        return HcRouteResult.ConsentRequired
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportFlowViewModelTest {

    private val file = newDbFile()
    private lateinit var store: RoomWorkoutStore
    private val gateway = ScriptedGateway()

    @Before
    fun setUp() {
        // Los comandos se llaman desde el hilo de prueba; los resultados vuelven desde Dispatchers.IO.
        Dispatchers.setMain(UnconfinedTestDispatcher())
        store = RoomWorkoutStore.openFile(appContext(), file).also { it.clock = Clock.fixed(NOW, ZoneOffset.UTC) }
        gateway.sessions = listOf(
            session("run-1"),
            session("bike-1", type = HcExerciseTypes.BIKING_STATIONARY, start = at(60), end = at(90)),
        )
    }

    @After
    fun tearDown() {
        runCatching { store.close() }
        file.deleteDb()
        Dispatchers.resetMain()
    }

    private fun model(gw: HealthRecordsGateway? = gateway) = ImportFlowViewModel(gw, store, CLOCK)

    private fun ImportFlowViewModel.await(predicate: (ImportFlowState) -> Boolean): ImportFlowState =
        runBlocking { withTimeout(5_000) { state.first(predicate) } }

    private fun ImportFlowViewModel.awaitPreview(): ImportFlowState.Preview =
        await { it is ImportFlowState.Preview && !it.saving } as ImportFlowState.Preview

    private fun ImportFlowViewModel.awaitSettled(): ImportFlowState =
        await { it !is ImportFlowState.Reading && !(it is ImportFlowState.Preview && it.saving) }

    private fun awaitDeferred(d: CompletableDeferred<Unit>) = runBlocking { withTimeout(5_000) { d.await() } }

    private fun stored() = runBlocking { store.all() }
    private fun counts() = runBlocking { store.rowCounts() }

    private fun ImportResult.Completed.keys(): Set<SessionKey> = workouts.map { it.key }.toSet()

    // ---------- apertura y lectura ----------

    @Test
    fun openingDoesNotReadAndWithoutGatewayStaysUnavailable() {
        val model = model()
        assertEquals(ImportFlowState.Idle, model.state.value)
        assertEquals(0, gateway.grantedCalls.get())
        assertEquals(0, gateway.readCalls.get())

        val none = model(null)
        assertEquals(ImportFlowState.Unavailable, none.state.value)
        none.read()
        none.cancel()
        none.reset()
        assertEquals(ImportFlowState.Unavailable, none.state.value)
    }

    @Test
    fun readsTheLastSevenDaysOfMiFitnessWithoutRoutesAndPersistsNothing() {
        gateway.sessions = gateway.sessions + listOf(
            session("other-1", origin = OTHER_APP, start = at(120), end = at(140)),
            session("walk-1", type = HcExerciseTypes.WALKING, start = at(200), end = at(230), route = HcRouteResult.ConsentRequired),
        )
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        assertEquals(listOf(TimeInterval(NOW.minus(Duration.ofDays(7)), NOW)), gateway.windows.toList())
        assertEquals(setOf("run-1", "bike-1", "walk-1"), preview.batch.workouts.map { it.key.externalId }.toSet())
        assertEquals(1, preview.batch.skippedOtherOrigins)
        assertEquals(0, gateway.routeRequests.get())
        assertTrue(preview.batch.workouts.all { it.session.route == null })
        // La vista previa no escribe nada.
        assertTrue(stored().isEmpty())
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun anEmptyWindowStillShowsItsPreviewBatch() {
        gateway.sessions = emptyList()
        val model = model()
        model.read()
        val preview = model.awaitPreview()
        assertTrue(preview.batch.workouts.isEmpty())
        assertEquals(NOW, preview.batch.checkpoint)

        // Nada que elegir: la confirmación vacía se ignora y no escribe.
        model.confirm(preview.batch, emptySet())
        assertSame(preview, model.state.value)
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun aDoubleTapStartsOneRead() {
        gateway.holds[0] = CompletableDeferred()
        val model = model()
        model.read()
        model.read()
        awaitDeferred(gateway.entered[0])
        assertEquals(ImportFlowState.Reading, model.state.value)
        gateway.holds.getValue(0).complete(Unit)
        model.awaitPreview()
        model.read()
        assertEquals(1, gateway.readCalls.get())
    }

    // ---------- permisos y errores de lectura ----------

    @Test
    fun missingPermissionNeedsAnExplicitRetry() {
        gateway.granted = ALL_PERMISSIONS - HcPermission.READ_EXERCISE
        val model = model()
        model.read()
        assertEquals(ImportFlowState.MissingPermission, model.awaitSettled())
        assertEquals(0, gateway.readCalls.get())

        // Volver a pulsar sin reiniciar no relanza; reiniciar y leer sí.
        gateway.granted = ALL_PERMISSIONS
        model.read()
        assertEquals(ImportFlowState.MissingPermission, model.state.value)
        model.reset()
        model.read()
        model.awaitPreview()
    }

    @Test
    fun revocationDuringReadIsReportedWithoutData() {
        gateway.readFailure = HcPermissionRevokedException(setOf(HcPermission.READ_EXERCISE))
        val model = model()
        model.read()
        assertEquals(ImportFlowState.Revoked, model.awaitSettled())

        val other = model()
        gateway.readFailure = SecurityException(SECRET)
        other.read()
        assertEquals(ImportFlowState.Revoked, other.awaitSettled())
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun readFailuresAreSanitizedAndRetryable() {
        gateway.readFailure = IOException(SECRET)
        val model = model()
        model.read()
        val failed = model.awaitSettled()
        assertEquals(ImportFlowState.ReadFailed, failed)
        assertFalse(failed.toString().contains("secreto"))

        gateway.readFailure = null
        model.reset()
        model.read()
        assertEquals(2, model.awaitPreview().batch.workouts.size)
    }

    // ---------- cancelación y lecturas obsoletas ----------

    @Test
    fun cancelStopsTheReadCooperatively() {
        gateway.holds[0] = CompletableDeferred()
        val model = model()
        model.read()
        awaitDeferred(gateway.entered[0])

        model.cancel()
        assertEquals(ImportFlowState.Idle, model.state.value)
        awaitDeferred(gateway.cancelled)
        assertEquals(ImportFlowState.Idle, model.state.value)

        model.read()
        model.awaitPreview()
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun aStaleReadThatIgnoresCancellationIsDiscarded() {
        val late = CountDownLatch(1)
        gateway.blocks[0] = late
        gateway.byCall[0] = listOf(session("stale-1"))
        gateway.byCall[1] = listOf(session("fresh-1"))
        val model = model()
        model.read()
        awaitDeferred(gateway.entered[0])

        model.reset()
        model.read()
        val fresh = model.awaitPreview()
        assertEquals(setOf("fresh-1"), fresh.batch.workouts.map { it.key.externalId }.toSet())

        late.countDown()
        awaitDeferred(gateway.finished[0])
        Thread.sleep(200) // margen para que la lectura antigua intente publicar
        assertSame(fresh, model.state.value)
    }

    @Test
    fun clearingTheModelCancelsAnOngoingRead() {
        gateway.holds[0] = CompletableDeferred()
        val owner = ViewModelStore()
        val model = model()
        owner.put("import", model)
        model.read()
        awaitDeferred(gateway.entered[0])

        owner.clear()
        awaitDeferred(gateway.cancelled)
        assertTrue(counts().values.all { it == 0 })
    }

    // ---------- confirmación ----------

    @Test
    fun confirmRejectsAnotherBatchAndEmptySelection() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        // Mismo contenido, otra instancia: la identidad es por referencia.
        model.confirm(preview.batch.copy(), preview.batch.keys())
        assertSame(preview, model.state.value)
        model.confirm(preview.batch, emptySet())
        assertSame(preview, model.state.value)
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun aKeyOutsideThePreviewIsNotSaved() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()
        val foreign = SessionKey(preview.batch.workouts.first().key.sourceId, "not-in-batch")

        model.confirm(preview.batch, preview.batch.keys() + foreign)
        assertEquals(ImportFlowState.SaveFailed, model.awaitSettled())
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun confirmingAllSavesOnceAndRepeatingDoesNotDuplicate() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()
        model.confirm(preview.batch, preview.batch.keys())
        val result = (model.awaitSettled() as ImportFlowState.Result).result
        assertEquals(ImportCommitStatus.COMPLETED, result.status)
        assertEquals(2, result.created)
        assertEquals(2, stored().size)

        model.reset()
        model.read()
        val again = model.awaitPreview()
        model.confirm(again.batch, again.batch.keys())
        val repeat = (model.awaitSettled() as ImportFlowState.Result).result
        assertEquals(ImportCommitStatus.COMPLETED, repeat.status)
        assertEquals(0, repeat.created)
        assertEquals(2, repeat.unchanged)
        assertEquals(2, stored().size)
    }

    @Test
    fun aPartialSelectionIsStillAResult() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()
        val one = preview.batch.workouts.first { it.key.externalId == "run-1" }.key

        model.confirm(preview.batch, setOf(one))
        val result = (model.awaitSettled() as ImportFlowState.Result).result
        assertEquals(ImportCommitStatus.PARTIAL, result.status)
        assertEquals(1, result.created)
        assertEquals(1, result.unselected)
        assertFalse(result.checkpointAdvanced)
        assertEquals(listOf(one), stored().map { it.key })
    }

    @Test
    fun aDoubleConfirmCommitsOnce() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = AtomicInteger()
        store.beforeImportStateWrite = {
            writes.incrementAndGet()
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        model.confirm(preview.batch, preview.batch.keys())
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        model.confirm(preview.batch, preview.batch.keys())
        release.countDown()

        assertTrue(model.awaitSettled() is ImportFlowState.Result)
        assertEquals(1, writes.get())
        assertEquals(2, stored().size)
    }

    @Test
    fun cancelResetAndReadDoNotInterruptAStartedConfirmation() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        store.beforeImportStateWrite = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        model.confirm(preview.batch, preview.batch.keys())
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        model.cancel()
        model.reset()
        model.read()
        val saving = model.state.value
        assertTrue(saving is ImportFlowState.Preview && saving.saving)
        assertEquals(1, gateway.readCalls.get())

        release.countDown()
        val result = (model.awaitSettled() as ImportFlowState.Result).result
        assertEquals(ImportCommitStatus.COMPLETED, result.status)
        assertEquals(2, stored().size)
    }

    // ---------- permisos antes de guardar ----------

    @Test
    fun revokedExercisePermissionBeforeSavingWritesNothing() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        gateway.granted = emptySet()
        model.confirm(preview.batch, preview.batch.keys())
        assertEquals(ImportFlowState.Revoked, model.awaitSettled())
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun aReducedGrantAfterReviewWritesNothing() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        // La vista previa se hizo con pulso; retirarlo cambia lo que el usuario revisó.
        gateway.granted = ALL_PERMISSIONS - HcPermission.READ_HEART_RATE
        model.confirm(preview.batch, preview.batch.keys())
        assertEquals(ImportFlowState.Revoked, model.awaitSettled())
        assertTrue(counts().values.all { it == 0 })
    }

    @Test
    fun aRouteGrantChangeDoesNotBlockSaving() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()

        // Las rutas nunca se leen en esta vía: retirar su permiso no afecta a lo revisado.
        gateway.granted = ALL_PERMISSIONS - HcPermission.READ_EXERCISE_ROUTES
        model.confirm(preview.batch, preview.batch.keys())
        assertTrue(model.awaitSettled() is ImportFlowState.Result)
        assertTrue(stored().all { it.route == null })
    }

    @Test
    fun permissionCheckFailuresAreSanitized() {
        val model = model()
        model.read()
        val preview = model.awaitPreview()
        gateway.grantedFailure = SecurityException(SECRET)
        model.confirm(preview.batch, preview.batch.keys())
        assertEquals(ImportFlowState.Revoked, model.awaitSettled())

        val other = model()
        gateway.grantedFailure = null
        other.read()
        val second = other.awaitPreview()
        gateway.grantedFailure = IOException(SECRET)
        other.confirm(second.batch, second.batch.keys())
        val failed = other.awaitSettled()
        assertEquals(ImportFlowState.SaveFailed, failed)
        assertFalse(failed.toString().contains("secreto"))
        assertTrue(counts().values.all { it == 0 })
    }

    // ---------- fallo de almacenamiento ----------

    @Test
    fun aStoreFailureRollsBackAndAllowsAnExplicitRetry() {
        store.beforeImportStateWrite = { throw IllegalStateException(SECRET) }
        val model = model()
        model.read()
        val preview = model.awaitPreview()
        model.confirm(preview.batch, preview.batch.keys())
        val failed = model.awaitSettled()
        assertEquals(ImportFlowState.SaveFailed, failed)
        assertFalse(failed.toString().contains("secreto"))
        assertTrue(counts().values.all { it == 0 })

        // Sin reintento implícito: sólo una nueva lectura explícita.
        model.read()
        assertEquals(ImportFlowState.SaveFailed, model.state.value)
        assertEquals(1, gateway.readCalls.get())

        store.beforeImportStateWrite = null
        model.reset()
        model.read()
        val again = model.awaitPreview()
        model.confirm(again.batch, again.batch.keys())
        val result = (model.awaitSettled() as ImportFlowState.Result).result
        assertEquals(ImportCommitStatus.COMPLETED, result.status)
        assertEquals(2, stored().size)
        assertNull(stored().firstOrNull { it.route != null })
    }
}
