package dev.mifitrea.ui.integration

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.MainActivity
import dev.mifitrea.data.local.RoomWorkoutStore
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// en-GB y es-ES: reloj de 24 h, sin separadores que dependan del JDK.
private const val EN = "en-rGB-w411dp-h891dp"
private const val ES = "es-rES-w411dp-h891dp"
private const val TIMEOUT_MS = 10_000L

/**
 * Flujo de demostración de extremo a extremo: MainActivity real, WorkoutsRoute y la base Room de la
 * aplicación. Solo usa las dos sesiones sintéticas de la demo. Los textos esperados se escriben
 * literalmente para que una traducción ausente o cambiada haga fallar la prueba.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DemoFlowIntegrationTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var scenario: ActivityScenario<MainActivity>? = null

    private val compose = createEmptyComposeRule()

    /** La instancia de Room es un singleton de proceso: cada prueba empieza y termina sin ella. */
    private val cleanDatabase = object : ExternalResource() {
        override fun before() = reset()
        override fun after() = reset()

        private fun reset() {
            RoomWorkoutStore.open(context).close()
            context.deleteDatabase(RoomWorkoutStore.DATABASE_NAME)
        }
    }

    private val closeActivity = object : ExternalResource() {
        override fun after() {
            scenario?.close()
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(cleanDatabase).around(compose).around(closeActivity)

    // ---- Flujo principal ----

    @Test
    @Config(qualifiers = EN)
    fun `english demo flow from empty history to route detail and repeated load`() = mainFlow(English)

    @Test
    @Config(qualifiers = ES)
    fun `spanish demo flow from empty history to route detail and repeated load`() = mainFlow(Spanish)

    private fun mainFlow(t: Texts) {
        launch()
        assertEmptyStart(t)

        sync(t)
        waitFor(hasText(t.loadedTwo))
        visible(hasText(t.demoStrip))
        assertEquals(setOf("demo-t01", "demo-t02"), storedIds())

        openSession(t.walkCard)
        visible(hasText(t.detailTitle))
        visible(hasText(t.demoStrip))
        visible(hasText(t.walk))
        compose.onAllNodes(hasText(t.demoSource)).assertCountEquals(2) // cabecera y procedencia
        compose.onNode(hasText(t.simulatedRoute)).assertIsNotDisplayed() // exige desplazarse
        scrollTo(hasText(t.activeTime) and hasText("41 min"))
        scrollTo(hasText(t.pace) and hasText(t.walkPace))
        scrollTo(hasText(t.routeSummary))
        scrollTo(hasText(t.simulatedRoute))
        assertAbsent(hasText(t.phoneRoute))
        compose.onNode(hasText(t.demoStrip)).assertIsDisplayed() // fijo al desplazar

        compose.onNode(hasText(t.back) and hasClickAction()).performClick()
        waitFor(hasScrollToNodeAction())
        assertAbsent(hasText(t.detailTitle))
        scrollList(hasText(t.historyTitle))

        sync(t)
        waitFor(hasText(t.repeated))
        assertEquals(2, storedCount())
        assertNoRuntimePermissions()
    }

    // ---- Interior, 18 min y alternativa textual ----

    @Test
    @Config(qualifiers = EN)
    fun `english indoor detail shows 18 active minutes and heart rate as text`() = indoorFlow(English)

    @Test
    @Config(qualifiers = ES)
    fun `spanish indoor detail shows 18 active minutes and heart rate as text`() = indoorFlow(Spanish)

    private fun indoorFlow(t: Texts) {
        launch()
        assertEmptyStart(t)
        sync(t)
        waitFor(hasText(t.loadedTwo))

        openSession(t.indoorCard)
        visible(hasText(t.indoor))
        scrollTo(hasText(t.date) and hasText(t.indoorDate))
        scrollTo(hasText(t.elapsedTime) and hasText("20 min"))
        scrollTo(hasText(t.activeTime) and hasText("18 min"))
        scrollTo(hasText(t.indoorPause))
        scrollTo(hasText(t.heartSummary))
        assertAbsent(hasText(t.heartSegment2))

        scrollTo(hasText(t.showAsText) and hasClickAction())
        compose.onNode(hasText(t.showAsText)).performClick()
        scrollTo(hasText(t.heartSegment1))
        scrollTo(hasText(t.heartSegment2))
        scrollTo(hasText(t.heartSegment3))
        scrollTo(hasText(t.heartPause))
        scrollTo(hasText(t.noRoute))
        assertAbsent(hasText(t.simulatedRoute))
        assertNoRuntimePermissions()
    }

    // ---- Recuperación ----

    @Test
    @Config(qualifiers = EN)
    fun `english recreation keeps the detail and a new activity reads Room again`() = recoveryFlow(English)

    @Test
    @Config(qualifiers = ES)
    fun `spanish recreation keeps the detail and a new activity reads Room again`() = recoveryFlow(Spanish)

    private fun recoveryFlow(t: Texts) {
        launch()
        assertEmptyStart(t)
        sync(t)
        waitFor(hasText(t.loadedTwo))
        openSession(t.walkCard)

        scenario!!.recreate()
        waitFor(hasText(t.detailTitle))
        visible(hasText(t.walk))
        scrollTo(hasText(t.simulatedRoute))

        // Actividad, ViewModel e instancia de Room nuevos: los datos solo pueden venir del fichero.
        scenario!!.close()
        RoomWorkoutStore.open(context).close()
        launch()

        waitFor(hasText(t.lastLoadPrefix, substring = true))
        assertAbsent(hasText(t.loadedTwo))
        assertAbsent(hasText(t.emptyTitle))
        visible(hasText(t.demoStrip))
        openSession(t.indoorCard)
        scrollTo(hasText(t.activeTime) and hasText("18 min"))
        assertEquals(2, storedCount())
    }

    // ---- Sin duplicados en pantalla (ventana alta: se componen todas las tarjetas) ----

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp")
    fun `english repeated load does not duplicate cards`() = noDuplicateCards(English)

    @Test
    @Config(qualifiers = "es-rES-w411dp-h2000dp")
    fun `spanish repeated load does not duplicate cards`() = noDuplicateCards(Spanish)

    private fun noDuplicateCards(t: Texts) {
        launch()
        assertEmptyStart(t)
        sync(t)
        waitFor(hasText(t.loadedTwo))
        assertCards(t)
        sync(t)
        waitFor(hasText(t.repeated))
        assertCards(t)
        assertEquals(2, storedCount())
    }

    /** La caminata aparece como «último» y en el historial; la sesión interior, solo en el historial. */
    private fun assertCards(t: Texts) {
        compose.onAllNodes(hasText(t.walkCard) and hasClickAction()).assertCountEquals(2)
        compose.onAllNodes(hasText(t.indoorCard) and hasClickAction()).assertCountEquals(1)
    }

    // ---- Tema oscuro y texto al 200 % ----

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h891dp-night")
    fun `english flow remains reachable in dark theme with large text`() = darkLargeText(English)

    @Test
    @Config(qualifiers = "es-rES-w411dp-h891dp-night")
    fun `spanish flow remains reachable in dark theme with large text`() = darkLargeText(Spanish)

    private fun darkLargeText(t: Texts) {
        RuntimeEnvironment.setFontScale(2f)
        launch()
        scenario!!.onActivity {
            val config = it.resources.configuration
            assertEquals(2f, config.fontScale)
            assertEquals(Configuration.UI_MODE_NIGHT_YES, config.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        }
        assertEmptyStart(t)
        sync(t)
        waitFor(hasText(t.loadedTwo))

        openSession(t.walkCard)
        visible(hasText(t.demoStrip))
        visible(hasText(t.back) and hasClickAction())
        scrollTo(hasText(t.routeSummary))
        // Orden de composición: el primer botón es el del pulso y el segundo el del recorrido.
        val buttons = compose.onAllNodes(hasText(t.showAsText) and hasClickAction())
        buttons.assertCountEquals(2)
        buttons[1].performScrollTo().performClick()
        scrollTo(hasText(t.routeSegment1))
        scrollTo(hasText(t.simulatedRoute))

        // Vuelta con el gesto o botón Atrás del sistema.
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasScrollToNodeAction())
        openSession(t.indoorCard)
        scrollTo(hasText(t.noRoute))
    }

    // ---- Apoyo ----

    @Test
    @Config(qualifiers = ES)
    fun syncEntryNeverRequestsAccessOrWrites() {
        launch()
        waitFor(hasText("Sincronizar"))
        compose.onNode(hasText("Sincronizar")).performClick()
        waitFor(hasText("Importar desde Mi Fitness") or hasText("Importación no disponible"))
        visible(hasText("Xiaomi Smart Band 10"))
        assertAbsent(hasText("Abrir Mi Fitness"))
        assertNoRuntimePermissions()
        assertEquals(0, storedCount())
        compose.onNode(hasText("Cerrar")).performScrollTo().performClick()
        waitFor(hasText("Sincronizar"))
        assertNoRuntimePermissions()
    }

    @Test
    @Config(qualifiers = EN)
    fun bluetoothPanelAvailableWithoutMiFitness() {
        launch()
        waitFor(hasText("Sync"))
        compose.onNode(hasText("Sync")).performClick()
        waitFor(hasText("Xiaomi Smart Band 10"))
        visible(hasText("Xiaomi Smart Band 10"))
        assertAbsent(hasText("Open Mi Fitness"))
        assertAbsent(hasText("Connected over Bluetooth"))
        assertNoRuntimePermissions()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    /** Espera a un resultado asíncrono (Room usa hilos propios) sin pausas fijas. */
    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertEmptyStart(t: Texts) {
        waitFor(hasScrollToNodeAction())
        visible(hasText(t.bandTitle))
        visible(hasText(t.demoTitle))
        assertEquals(0, storedCount())
        scrollList(hasText(t.neverLoaded))
        scrollList(hasText(t.emptyTitle))
        assertAbsent(hasText(t.demoStrip))
        assertAbsent(hasText(t.walk))
    }

    private fun sync(t: Texts) {
        val button = hasText(t.syncDemo) and hasClickAction()
        scrollList(button)
        compose.onNode(button).performClick()
    }

    private fun openSession(cardSummary: String) {
        val card = hasText(cardSummary) and hasClickAction()
        scrollList(card)
        compose.onAllNodes(card).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun scrollList(matcher: SemanticsMatcher) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
    }

    private fun scrollTo(matcher: SemanticsMatcher) {
        compose.onNode(matcher).performScrollTo().assertIsDisplayed()
    }

    private fun visible(matcher: SemanticsMatcher) {
        compose.onNode(matcher).assertIsDisplayed()
    }

    private fun assertAbsent(matcher: SemanticsMatcher) {
        compose.onAllNodes(matcher).assertCountEquals(0)
    }

    private fun storedIds(): Set<String> = runBlocking {
        RoomWorkoutStore.open(context).all().map { it.key.externalId }.toSet()
    }

    private fun storedCount(): Int = runBlocking { RoomWorkoutStore.open(context).all().size }

    private fun assertNoRuntimePermissions() {
        val declared = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        val expected = setOf("EXERCISE", "DISTANCE", "STEPS", "SPEED", "HEART_RATE", "ACTIVE_CALORIES_BURNED")
            .map { "android.permission.health.READ_$it" }.toSet()
        val bluetooth = setOf("android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH", "android.permission.BLUETOOTH_SCAN")
        val platform = declared.filter { it.startsWith("android.permission.") }.toSet()
        assertTrue("Bluetooth Connect declared", "android.permission.BLUETOOTH_CONNECT" in platform)
        assertEquals(expected, platform - bluetooth)
        assertEquals(expected, dev.mifitrea.ui.importflow.workoutPermissions)
        scenario!!.onActivity { assertNull(shadowOf(it).lastRequestedPermission) }
    }

    private class Texts(
        val bandTitle: String,
        val detailTitle: String,
        val historyTitle: String,
        val back: String,
        val demoTitle: String,
        val demoStrip: String,
        val demoSource: String,
        val syncDemo: String,
        val neverLoaded: String,
        val lastLoadPrefix: String,
        val emptyTitle: String,
        val loadedTwo: String,
        val repeated: String,
        val walk: String,
        val walkCard: String,
        val walkPace: String,
        val indoor: String,
        val indoorCard: String,
        val indoorDate: String,
        val indoorPause: String,
        val date: String,
        val elapsedTime: String,
        val activeTime: String,
        val pace: String,
        val routeSummary: String,
        val routeSegment1: String,
        val simulatedRoute: String,
        val phoneRoute: String,
        val noRoute: String,
        val showAsText: String,
        val heartSummary: String,
        val heartSegment1: String,
        val heartSegment2: String,
        val heartSegment3: String,
        val heartPause: String,
    )

    private companion object {
        val English = Texts(
            bandTitle = "Band",
            detailTitle = "Workout",
            historyTitle = "Workouts",
            back = "Back",
            demoTitle = "Demo mode · invented data",
            demoStrip = "DEMO · invented data",
            demoSource = "DEMO · synthetic data",
            syncDemo = "Sync demo",
            neverLoaded = "No completed demo load yet.",
            lastLoadPrefix = "Last completed demo load:",
            emptyTitle = "No workouts yet",
            loadedTwo = "Demo load finished. Workouts added: 2. Updated: 0. Unchanged: 0.",
            repeated = "Demo load finished. Workouts added: 0. Updated: 0. Unchanged: 2.",
            walk = "Outdoor walk",
            walkCard = "41 min active · 3.20 km",
            walkPace = "12:49 min/km",
            indoor = "Indoor run",
            indoorCard = "18 min active",
            indoorDate = "10 November 2026",
            indoorPause = "18:08 to 18:10 (2 min)",
            date = "Date",
            elapsedTime = "Elapsed time",
            activeTime = "Active time",
            pace = "Average pace",
            routeSummary = "Route without a map, north up: 82 points in 3 segments. Start: 10:00. End: 10:44.",
            routeSegment1 = "Segment 1: 10:00 to 10:14, 30 points.",
            simulatedRoute = "Simulated route for the demo. No GPS was used.",
            phoneRoute = "Route recorded with the phone’s GPS.",
            noRoute = "No route recorded for this workout.",
            showAsText = "Show as text",
            heartSummary = "Heart rate from 18:00 to 18:19: lowest sample 100 bpm, highest 129 bpm; " +
                "99 samples in 3 segments. Missing data is left blank.",
            heartSegment1 = "Segment 1: 18:00 to 18:07, 100 to 129 bpm, 48 samples.",
            heartSegment2 = "Segment 2: 18:10 to 18:11, 118 to 129 bpm, 12 samples.",
            heartSegment3 = "Segment 3: 18:13 to 18:19, 100 to 129 bpm, 39 samples.",
            heartPause = "Pause from 18:08 to 18:10.",
        )

        val Spanish = Texts(
            bandTitle = "Pulsera",
            detailTitle = "Entrenamiento",
            historyTitle = "Entrenamientos",
            back = "Volver",
            demoTitle = "Modo demo · datos inventados",
            demoStrip = "DEMO · datos inventados",
            demoSource = "DEMO · datos sintéticos",
            syncDemo = "Sincronizar demo",
            neverLoaded = "Todavía no se ha completado ninguna carga de demo.",
            lastLoadPrefix = "Última carga de demo completada:",
            emptyTitle = "Aún no hay entrenamientos",
            loadedTwo = "Carga de demo terminada. Entrenamientos nuevos: 2. Actualizados: 0. Sin cambios: 0.",
            repeated = "Carga de demo terminada. Entrenamientos nuevos: 0. Actualizados: 0. Sin cambios: 2.",
            walk = "Caminata al aire libre",
            walkCard = "41 min activos · 3,20 km",
            walkPace = "12:49 min/km",
            indoor = "Carrera en interior",
            indoorCard = "18 min activos",
            indoorDate = "10 de noviembre de 2026",
            indoorPause = "De 18:08 a 18:10 (2 min)",
            date = "Fecha",
            elapsedTime = "Tiempo transcurrido",
            activeTime = "Tiempo activo",
            pace = "Ritmo medio",
            routeSummary = "Recorrido sin mapa, norte arriba: 82 puntos en 3 tramos. Inicio: 10:00. Fin: 10:44.",
            routeSegment1 = "Tramo 1: de 10:00 a 10:14, 30 puntos.",
            simulatedRoute = "Recorrido simulado para la demo. No se ha usado el GPS.",
            phoneRoute = "Recorrido registrado con el GPS del teléfono.",
            noRoute = "Sin recorrido registrado para este entrenamiento.",
            showAsText = "Ver como texto",
            heartSummary = "Frecuencia cardiaca de 18:00 a 18:19: muestra mínima 100 lpm, máxima 129 lpm; " +
                "99 muestras en 3 tramos. Los datos ausentes quedan en blanco.",
            heartSegment1 = "Tramo 1: de 18:00 a 18:07, de 100 a 129 lpm, 48 muestras.",
            heartSegment2 = "Tramo 2: de 18:10 a 18:11, de 118 a 129 lpm, 12 muestras.",
            heartSegment3 = "Tramo 3: de 18:13 a 18:19, de 100 a 129 lpm, 39 muestras.",
            heartPause = "Pausa de 18:08 a 18:10.",
        )
    }
}
