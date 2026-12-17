package dev.mifitrea.ui.integration

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.R
import dev.mifitrea.data.healthconnect.FakeHealthRecordsGateway
import dev.mifitrea.data.healthconnect.HcExerciseSession
import dev.mifitrea.data.healthconnect.HcExerciseTypes
import dev.mifitrea.data.healthconnect.HcPage
import dev.mifitrea.data.healthconnect.HcPermission
import dev.mifitrea.data.healthconnect.HcRoutePoint
import dev.mifitrea.data.healthconnect.HcRouteResult
import dev.mifitrea.data.healthconnect.HealthRecordsGateway
import dev.mifitrea.data.healthconnect.MI_FITNESS
import dev.mifitrea.data.healthconnect.OTHER_APP
import dev.mifitrea.data.healthconnect.WorkoutNormalizer
import dev.mifitrea.data.healthconnect.at
import dev.mifitrea.data.healthconnect.session
import dev.mifitrea.data.local.ImportCommitResult
import dev.mifitrea.data.local.ImportCommitStatus
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.data.local.deleteDb
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.ui.flow.WorkoutsRoute
import dev.mifitrea.ui.importflow.ImportFlowScreen
import dev.mifitrea.ui.importflow.ImportFlowState
import dev.mifitrea.ui.importflow.ImportFlowViewModel
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Ventana alta: todas las tarjetas se componen sin desplazarse.
private const val EN = "en-rGB-w411dp-h3000dp"
private const val ES = "es-rES-w411dp-h3000dp"
private const val TIMEOUT_MS = 10_000L
private const val READ = "import_read"
private const val EXIT = "import_exit"

/**
 * Recorrido completo de importación: ImportFlowScreen, su ViewModel, Room sobre un fichero temporal
 * y, al final, WorkoutsRoute. La fuente de salud es simulada y todos los registros son inventados.
 * Los nombres de las pruebas son cortos porque Robolectric los incluye en la ruta temporal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportFlowIntegrationTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val clock = Clock.fixed(Instant.parse("2026-01-12T12:00:00Z"), ZoneOffset.UTC)

    private val sourceId = WorkoutNormalizer.sourceFor(MI_FITNESS).id
    private val runKey = SessionKey(sourceId, "synthetic-run")
    private val rideKey = SessionKey(sourceId, "synthetic-ride")

    private val fake = FakeHealthRecordsGateway(
        pages = listOf(
            listOf(
                // La ruta está en el origen para comprobar que no se pide ni se guarda.
                session(
                    runKey.externalId,
                    route = HcRouteResult.Data(listOf(HcRoutePoint(at(1), 0.0, 0.0))),
                ),
                session(
                    rideKey.externalId,
                    type = HcExerciseTypes.BIKING_STATIONARY,
                    start = at(60),
                    end = at(90),
                ),
                session("synthetic-foreign", start = at(120), end = at(140), origin = OTHER_APP),
            ),
        ),
    )

    private var permissionChecks = 0
    private val windows = mutableListOf<TimeInterval>()

    private val gateway = object : HealthRecordsGateway by fake.gateway {
        override suspend fun grantedPermissions(): Set<HcPermission> {
            permissionChecks++
            return fake.gateway.grantedPermissions()
        }

        override suspend fun readSessions(window: TimeInterval, pageToken: String?): HcPage<HcExerciseSession> {
            windows += window
            return fake.gateway.readSessions(window, pageToken)
        }
    }

    private lateinit var file: File
    private lateinit var store: RoomWorkoutStore
    private var exits = 0

    private val database = object : ExternalResource() {
        override fun before() {
            file = File(context.cacheDir, "if.db")
            file.deleteDb()
            store = openStore()
        }

        override fun after() {
            store.close()
            file.deleteDb()
        }
    }

    // La app no incluye el manifiesto de pruebas de Compose: la actividad vacía se registra aquí.
    private val registerHost = object : ExternalResource() {
        override fun before() {
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }

    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(database).around(registerHost).around(compose)

    private lateinit var model: ImportFlowViewModel
    private var shownModel by mutableStateOf<ImportFlowViewModel?>(null)
    private var historyStore by mutableStateOf<RoomWorkoutStore?>(null)

    @Test
    @Config(qualifiers = EN)
    fun flowEn() = fullFlow()

    @Test
    @Config(qualifiers = ES)
    fun flowEs() = fullFlow()

    @Test
    @Config(qualifiers = EN)
    fun cancelEn() = cancelFlow()

    @Test
    @Config(qualifiers = ES)
    fun cancelEs() = cancelFlow()

    @Test
    @Config(qualifiers = EN)
    fun missingExerciseDoesNotQueryOrSave() {
        fake.granted = fake.granted - HcPermission.READ_EXERCISE
        show()
        compose.onNode(hasTestTag(READ)).performClick()
        awaitResult<ImportFlowState.MissingPermission>()
        assertTrue(windows.isEmpty())
        assertNothingSaved()
    }

    @Test
    @Config(qualifiers = EN)
    fun revokeBetweenPreviewAndConfirm() {
        show()
        read()
        card(R.string.workout_sport_indoor_run).performClick()
        fake.granted = fake.granted - HcPermission.READ_HEART_RATE
        button(text(R.string.import_confirm, 1)).performClick()
        awaitResult<ImportFlowState.Revoked>()
        assertNothingSaved()
    }

    @Test
    @Config(qualifiers = EN)
    fun previousPreviewCannotAuthorizeNewRead() {
        show()
        read()
        val old = (model.state.value as ImportFlowState.Preview).batch
        compose.runOnUiThread { model.cancel() }
        read()
        compose.runOnUiThread { model.confirm(old, setOf(runKey)) }
        val current = model.state.value as ImportFlowState.Preview
        assertTrue(current.batch !== old && !current.saving)
        assertNothingSaved()
    }

    private fun cancelFlow() {
        show()
        assertNothingRead()

        read()
        card(R.string.workout_sport_indoor_run).performClick()
        card(R.string.workout_sport_indoor_run).assertIsOn()
        assertNothingSaved()

        button(text(R.string.import_cancel)).performClick()
        compose.waitUntil(TIMEOUT_MS) { model.state.value == ImportFlowState.Idle }
        waitFor(hasTestTag(READ))
        assertNothingSaved()
        assertEquals(1, windows.size)

        // Una lectura nueva no recupera la selección descartada.
        read()
        card(R.string.workout_sport_indoor_run).assertIsOff()
        button(text(R.string.import_confirm, 0)).assertIsNotEnabled()
        assertNothingSaved()
    }

    private fun fullFlow() {
        show()
        assertNothingRead()

        // Primera importación: solo la sesión elegida.
        read()
        val first = importRun()
        assertEquals(ImportCommitStatus.PARTIAL, first.status)
        assertEquals(1, first.created)
        assertEquals(1, first.unselected)
        assertEquals(1, first.skippedOtherOrigins)
        assertStoredOnlyRun()
        val rows = runBlocking { store.rowCounts() }

        compose.onNode(hasTestTag(EXIT)).performClick()
        compose.waitForIdle()
        assertEquals(1, exits)

        // Fichero cerrado y abierto de nuevo, con ViewModel nuevo.
        store.close()
        store = openStore()
        assertStoredOnlyRun()

        compose.runOnUiThread {
            model = newModel()
            shownModel = model
        }
        waitFor(hasTestTag(READ))
        assertEquals(1, windows.size)

        read()
        val second = importRun()
        assertEquals(0, second.created)
        assertEquals(0, second.updated)
        assertEquals(1, second.unchanged)
        assertStoredOnlyRun()
        assertEquals(rows, runBlocking { store.rowCounts() })
        assertEquals(2, windows.size)

        assertHistoryAndDetail()

        assertEquals(0, fake.routeRequests)
        assertNull(shadowOf(compose.activity).lastRequestedPermission)
    }

    @Test
    @Config(qualifiers = ES)
    fun realHistoryHidesExistingDemosWithoutDeletingThem() {
        show()
        runBlocking {
            dev.mifitrea.domain.SyncEngine(store).sync(dev.mifitrea.domain.DemoWorkoutSource())
            assertEquals(2, store.all().size)
        }
        read()
        assertEquals(1, importRun().created)
        assertEquals(3, runBlocking { store.all().size })
        assertHistoryAndDetail()
    }

    private fun assertHistoryAndDetail() {
        compose.runOnUiThread { historyStore = store }
        val imported = text(R.string.workout_source_imported_via, WorkoutNormalizer.INTERMEDIARY)
        // La lista también tiene chips con el nombre del deporte; la tarjeta además nombra el origen.
        val card = hasClickAction() and hasText(text(R.string.workout_sport_indoor_run)) and hasText(imported)
        waitFor(card)
        assertAbsent(hasText(text(R.string.workout_sync_demo)))
        assertAbsent(hasText(text(R.string.workout_sport_outdoor_walk)))
        assertAbsent(hasText(text(R.string.workout_sport_indoor_cycling)))
        assertNoBandOrDemoSource()

        compose.onAllNodes(card).onFirst().performClick()
        waitFor(hasText(text(R.string.workout_detail_title)))
        compose.onNode(hasText(text(R.string.workout_sport_indoor_run))).assertIsDisplayed()
        compose.onAllNodes(hasText(imported)).assertCountEquals(2) // cabecera y procedencia
        assertNoBandOrDemoSource()
        assertAbsent(hasText("DEMO", substring = true))
    }

    private fun assertNoBandOrDemoSource() {
        for (claim in listOf(
            text(R.string.workout_source_direct),
            text(R.string.workout_source_demo),
            text(R.string.workout_demo_mark_all),
            text(R.string.workout_demo_mark_some),
        )) {
            assertAbsent(hasText(claim))
        }
        assertAbsent(hasText("Band 10", substring = true, ignoreCase = true))
    }

    // ---- Apoyo ----

    private fun openStore(): RoomWorkoutStore =
        RoomWorkoutStore.openFile(context, file).also { it.clock = clock }

    private fun newModel() = ImportFlowViewModel(gateway, store, clock)

    private fun show() {
        model = newModel()
        shownModel = model
        compose.setContent {
            MiFitReaTheme {
                val history = historyStore
                if (history != null) {
                    WorkoutsRoute(history)
                } else {
                    shownModel?.let { current ->
                        key(current) { ImportFlowScreen(current, onExit = { exits++ }) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** Pulsa el botón inicial y espera la vista previa: dos sesiones de Mi Fitness, sin selección. */
    private fun read() {
        waitFor(hasTestTag(READ))
        compose.onNode(hasTestTag(READ)).performClick()
        awaitResult<ImportFlowState.Preview>()
        waitFor(isToggleable())

        val batch = (model.state.value as ImportFlowState.Preview).batch
        assertEquals(setOf(runKey, rideKey), batch.workouts.map { it.key }.toSet())
        assertTrue(batch.workouts.all { it.origin == MI_FITNESS && it.session.route == null })
        val now = clock.instant()
        assertEquals(TimeInterval(now.minus(Duration.ofDays(7)), now), windows.last())

        compose.onAllNodes(isToggleable()).assertCountEquals(2)
        card(R.string.workout_sport_indoor_run).assertIsOff()
        card(R.string.workout_sport_indoor_cycling).assertIsOff()
    }

    private fun importRun(): ImportCommitResult {
        card(R.string.workout_sport_indoor_run).performClick()
        card(R.string.workout_sport_indoor_run).assertIsOn()
        button(text(R.string.import_confirm, 1)).assertIsEnabled().performClick()
        awaitResult<ImportFlowState.Result>()
        waitFor(hasTestTag(EXIT))
        return (model.state.value as ImportFlowState.Result).result
    }

    // Room and the reader return to Dispatchers.Main through Robolectric's paused looper.
    private inline fun <reified T : ImportFlowState> awaitResult() {
        compose.waitUntil(TIMEOUT_MS) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val s = model.state.value
            check(s is T || s !is ImportFlowState.ReadFailed && s !is ImportFlowState.SaveFailed &&
                s !is ImportFlowState.Revoked && s !is ImportFlowState.MissingPermission) { s::class.java.simpleName }
            s is T && (s !is ImportFlowState.Preview || !s.saving)
        }
    }

    private fun assertNothingRead() {
        waitFor(hasTestTag(READ))
        assertEquals(ImportFlowState.Idle, model.state.value)
        assertEquals(0, permissionChecks)
        assertEquals(0, windows.size)
        assertNothingSaved()
    }

    private fun assertNothingSaved() = runBlocking {
        assertTrue(store.rowCounts().values.all { it == 0 })
        assertNull(store.syncState(sourceId))
    }

    private fun assertStoredOnlyRun() = runBlocking {
        val stored = store.all().single()
        assertEquals(runKey, stored.key)
        assertEquals(Provenance.IMPORTED, stored.source.provenance)
        assertEquals(WorkoutNormalizer.INTERMEDIARY, stored.source.intermediary)
        assertNull(stored.route)
        assertEquals(MI_FITNESS, store.importProvenance(runKey)?.origin)
        assertNull(store.importProvenance(rideKey))
    }

    private fun text(id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    private fun card(sport: Int) = compose.onNode(isToggleable() and hasText(text(sport)))

    private fun button(label: String) = compose.onNode(hasClickAction() and hasText(label))

    /** Espera a un resultado asíncrono (Room usa hilos propios) sin pausas fijas. */
    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertAbsent(matcher: SemanticsMatcher) {
        compose.onAllNodes(matcher).assertCountEquals(0)
    }
}
