package dev.mifitrea.ui.integration

import android.content.Context
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.MainActivity
import dev.mifitrea.data.local.RoomWorkoutStore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Ventana alta: se componen todas las tarjetas y se pueden contar.
private const val EN = "en-rGB-w411dp-h3000dp"
private const val ES = "es-rES-w411dp-h3000dp"

/** Filtro por deporte y periodo sobre las dos sesiones sintéticas de la demo (noviembre de 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HistoryIntegrationTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var scenario: ActivityScenario<MainActivity>? = null

    private val compose = createEmptyComposeRule()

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

    @Test
    @Config(qualifiers = EN)
    fun `english sport filter changes summary and list but not the latest workout`() = sportFlow(English)

    @Test
    @Config(qualifiers = ES)
    fun `spanish sport filter changes summary and list but not the latest workout`() = sportFlow(Spanish)

    @Test
    @Config(qualifiers = EN)
    fun `english month selection reaches an empty month and returns`() = periodFlow(English)

    @Test
    @Config(qualifiers = ES)
    fun `spanish month selection reaches an empty month and returns`() = periodFlow(Spanish)

    private fun sportFlow(t: Texts) {
        loadDemo(t)
        present(hasText(t.activeTime) and hasText("59 min"))
        present(hasText(t.distance) and hasText(t.km) and hasText(t.incomplete))
        present(hasText(t.energy) and hasText("310 kcal"))
        cards(t.walkCard, 2)
        cards(t.indoorCard, 1)

        chip(t.indoor)
        present(hasText(t.activeTime) and hasText("18 min"))
        present(hasText(t.distance) and hasText(t.notAvailable))
        present(hasText(t.energy) and hasText("160 kcal"))
        cards(t.walkCard, 1) // solo el último entrenamiento, que no se filtra
        cards(t.indoorCard, 1)

        chip(t.allSports)
        present(hasText(t.activeTime) and hasText("59 min"))
        cards(t.walkCard, 2)
    }

    private fun periodFlow(t: Texts) {
        loadDemo(t)
        absent(hasText(t.activityTitle))
        chip(t.oneMonth)
        present(hasText(t.november))
        present(hasContentDescription(t.chartDescription))
        click(t.showDays)
        present(hasText(t.indoorDay))

        click(t.previous)
        present(hasText(t.october))
        present(hasText(t.emptyPeriod))
        absent(hasText(t.summary))
        absent(hasText(t.activityTitle))
        cards(t.walkCard, 1)
        cards(t.indoorCard, 0)

        // El periodo sobrevive a la recreación de la actividad.
        scenario!!.recreate()
        waitFor(hasText(t.october))
        click(t.goLatest)
        present(hasText(t.november))
        cards(t.walkCard, 2)

        click(t.next)
        present(hasText(t.emptyPeriod))
        click(t.seeAll)
        present(hasText(t.activeTime) and hasText("59 min"))
        absent(hasText(t.november))

        // Deporte y periodo a la vez.
        chip(t.indoor)
        chip(t.oneMonth)
        present(hasText(t.november))
        present(hasText(t.activeTime) and hasText("18 min"))
        cards(t.indoorCard, 1)
        cards(t.walkCard, 1)
    }

    private fun loadDemo(t: Texts) {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor(hasScrollToNodeAction())
        click(t.syncDemo)
        waitFor(hasText(t.loaded))
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000L) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun chip(label: String) = tap(hasText(label) and isSelectable())

    private fun click(label: String) = tap(hasText(label) and hasClickAction())

    private fun tap(matcher: SemanticsMatcher) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
        compose.onNode(matcher).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun present(matcher: SemanticsMatcher) {
        compose.onAllNodes(matcher).assertCountEquals(1)
    }

    private fun absent(matcher: SemanticsMatcher) {
        compose.onAllNodes(matcher).assertCountEquals(0)
    }

    private fun cards(summary: String, count: Int) {
        compose.onAllNodes(hasText(summary) and hasClickAction()).assertCountEquals(count)
    }

    private class Texts(
        val syncDemo: String,
        val loaded: String,
        val allSports: String,
        val indoor: String,
        val walkCard: String,
        val indoorCard: String,
        val activeTime: String,
        val distance: String,
        val energy: String,
        val km: String,
        val incomplete: String,
        val notAvailable: String,
        val oneMonth: String,
        val previous: String,
        val next: String,
        val november: String,
        val october: String,
        val summary: String,
        val activityTitle: String,
        val chartDescription: String,
        val showDays: String,
        val indoorDay: String,
        val emptyPeriod: String,
        val goLatest: String,
        val seeAll: String,
    )

    private companion object {
        val English = Texts(
            syncDemo = "Sync demo",
            loaded = "Demo load finished. Workouts added: 2. Updated: 0. Unchanged: 0.",
            allSports = "All",
            indoor = "Indoor run",
            walkCard = "41 min active · 3.20 km",
            indoorCard = "18 min active",
            activeTime = "Active time",
            distance = "Distance",
            energy = "Active energy",
            km = "3.20 km",
            incomplete = "Incomplete total. Workouts with data: 1/2",
            notAvailable = "Not available",
            oneMonth = "One month",
            previous = "Previous month",
            next = "Next month",
            november = "November 2026",
            october = "October 2026",
            summary = "Summary",
            activityTitle = "Activity by day",
            chartDescription = "Active time chart for November 2026. Days with workouts: 2 of 30.",
            showDays = "Show days as text",
            indoorDay = "10 November 2026: 1 workout, 18 min active",
            emptyPeriod = "No activity in this period.",
            goLatest = "Go to the latest month with activity",
            seeAll = "See all months",
        )

        val Spanish = Texts(
            syncDemo = "Sincronizar demo",
            loaded = "Carga de demo terminada. Entrenamientos nuevos: 2. Actualizados: 0. Sin cambios: 0.",
            allSports = "Todos",
            indoor = "Carrera en interior",
            walkCard = "41 min activos · 3,20 km",
            indoorCard = "18 min activos",
            activeTime = "Tiempo activo",
            distance = "Distancia",
            energy = "Energía activa",
            km = "3,20 km",
            incomplete = "Total incompleto. Entrenamientos con dato: 1/2",
            notAvailable = "No disponible",
            oneMonth = "Un mes",
            previous = "Mes anterior",
            next = "Mes siguiente",
            november = "Noviembre 2026",
            october = "Octubre 2026",
            summary = "Resumen",
            activityTitle = "Actividad por día",
            chartDescription = "Gráfica de tiempo activo de Noviembre 2026. Días con entrenamientos: 2 de 30.",
            showDays = "Ver días como texto",
            indoorDay = "10 de noviembre de 2026: 1 entrenamiento, 18 min activos",
            emptyPeriod = "No hay actividad en este periodo.",
            goLatest = "Ir al último mes con actividad",
            seeAll = "Ver todos los meses",
        )
    }
}
