package dev.mifitrea.ui.health

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.theme.MiFitReaTheme
import dev.mifitrea.ui.workouts.formatWhole
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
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

private const val EN = "en-rGB-w411dp-h3000dp"
private const val ES = "es-rES-w411dp-h3000dp"

/** Literal expected texts, so a missing or changed translation fails the test. */
private data class Texts(
    val locale: Locale,
    val title: String,
    val demoBanner: String,
    val pending: String,
    val weightKg: String,
    val weightDelta: String,
    val bmi: String,
    val openWeight: String,
    val workoutsOne: String,
    val workoutsNone: String,
    val back: String,
    val activity: String,
    val sleep: String,
    val spo2: String,
    val week: String,
    val inBed: String,
    val dayLabel: String,
    val stepsLine: String,
    val minutesMissing: String,
    val stepsGoal: String,
    val minutesGoal: String,
    val kcalGoal: String,
)

private val English = Texts(
    Locale.UK, "Health", "DEMO · invented data",
    "No data yet. Reading this series from the band is not available yet.",
    "71.5 kg", "−0.5 kg since the previous reading", "BMI 24.1", "Open weight",
    "1 workouts in the last 7 days", "No workouts in the last 7 days.", "Back",
    "Activity", "Sleep", "Blood oxygen", "Last 7 days", "Time in bed:", "Day:",
    "Steps: %s of %s", "Active minutes: no data, goal 30 min",
    "Steps goal: %s", "Active minutes goal: 40 min", "Active energy goal: 300 kcal",
)

private val Spanish = Texts(
    Locale("es", "ES"), "Salud", "DEMO · datos inventados",
    "Aún no hay datos. La lectura de esta serie desde la pulsera todavía no está disponible.",
    "71,5 kg", "−0,5 kg desde la lectura anterior", "IMC 24,1", "Abrir peso",
    "1 entrenamientos en los últimos 7 días", "Sin entrenamientos en los últimos 7 días.", "Atrás",
    "Actividad", "Sueño", "Oxígeno en sangre", "Últimos 7 días", "Tiempo en cama:", "Día:",
    "Pasos: %s de %s", "Minutos activos: sin datos, objetivo 30 min",
    "Objetivo de Pasos: %s", "Objetivo de Minutos activos: 40 min", "Objetivo de Energía activa: 300 kcal",
)

/** Health tab integration with invented data: modes, weight view, navigation and stored preferences. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthScreenTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
            context.getSharedPreferences(SharedHealthPreferences.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(SharedHealthPreferences.FILE, Context.MODE_PRIVATE)

    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 16)
    private var generation by mutableIntStateOf(0)
    private var scale = 0
    private var workouts = 0
    private val goalChanges = mutableListOf<HealthGoals>()

    private fun reading(id: String, daysAgo: Long, kg: Double, bmi: Double? = null, origin: ScaleOrigin = ScaleOrigin.DEVICE) =
        ScaleReading(
            id, today.minusDays(daysAgo).atTime(8, 0).atZone(zone).toInstant(), zone, origin,
            buildMap { put(ScaleMetric.WEIGHT, kg); bmi?.let { put(ScaleMetric.BMI, it) } },
        )

    private val realReadings = listOf(reading("a", 3, 72.0), reading("b", 0, 71.5, bmi = 24.1))

    private fun realSession(): WorkoutSession {
        val source = Source("import-file", Provenance.IMPORTED, "archivo")
        val start = today.atTime(10, 0).atZone(zone).toInstant()
        return WorkoutSession(
            SessionKey(source.id, "w1"), source, Sport.OUTDOOR_WALK, TimeInterval(start, start.plusSeconds(1800)), zone,
            pauses = Pauses.Documented(emptyList()), totals = Totals(steps = 2000, energy = Energy(activeKcal = 100.0)),
        )
    }

    private fun show(data: HealthData? = null, prefs: HealthPreferences? = null) {
        val sessions = listOf(realSession()) + DemoSessions.all
        val readings = realReadings + ScaleDemo.readings(today, zone)
        compose.setContent {
            MiFitReaTheme {
                key(generation) {
                    HealthScreen(
                        sessions = sessions, readings = readings,
                        onScale = { scale++ }, onWorkouts = { workouts++ },
                        data = data, onGoalsChange = { goalChanges += it }, today = today, prefs = prefs,
                    )
                }
            }
        }
    }

    /** Closes and reopens the tab: fresh screen state over the same preferences file. */
    private fun reopen() {
        generation++
        compose.waitForIdle()
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
    private fun text(t: String, substring: Boolean = false) = compose.onNode(hasText(t, substring = substring))
    private fun texts(t: String, substring: Boolean = false) = compose.onAllNodes(hasText(t, substring = substring))
    private fun button(t: String) = compose.onNode(hasText(t) and hasClickAction())

    // ---- Modes and weight ----

    @Test @Config(qualifiers = EN) fun `english real mode shows only real values and pending series`() = realMode(English)
    @Test @Config(qualifiers = ES) fun `spanish real mode shows only real values and pending series`() = realMode(Spanish)

    private fun realMode(t: Texts) {
        show()
        text(t.title).assertIsDisplayed()
        texts(t.demoBanner).assertCountEquals(0)
        // Weight: the latest real reading, its difference and BMI. Demo readings never appear.
        text(t.weightKg, substring = true).assertIsDisplayed()
        text(t.weightDelta).assertIsDisplayed()
        text(t.bmi).assertIsDisplayed()
        texts("DEMO").assertCountEquals(0)
        // Workouts: the real one only; the demo sessions are not counted or listed.
        text(t.workoutsOne).assertIsDisplayed()
        // Activity, sleep, heart rate, oxygen, stress and vitality have no source yet.
        texts(t.pending).assertCountEquals(6)
    }

    @Test @Config(qualifiers = EN) fun `english switching to demo and back replaces every value`() = modeSwitch(English)
    @Test @Config(qualifiers = ES) fun `spanish switching to demo and back replaces every value`() = modeSwitch(Spanish)

    private fun modeSwitch(t: Texts) {
        show()
        tap("health_demo_switch")
        text(t.demoBanner).assertIsDisplayed()
        texts("DEMO").assertCountEquals(1)
        texts(t.weightKg, substring = true).assertCountEquals(0)
        texts(t.pending).assertCountEquals(0)
        text(t.dayLabel, substring = true).assertIsDisplayed()
        text(t.workoutsNone).assertIsDisplayed()
        tap("health_demo_switch")
        texts(t.demoBanner).assertCountEquals(0)
        text(t.weightKg, substring = true).assertIsDisplayed()
        texts(t.pending).assertCountEquals(6)
    }

    @Test @Config(qualifiers = EN) fun `weight and workouts buttons call their destinations in both modes`() {
        show()
        tap("health_open_weight"); tap("health_open_workouts")
        tap("health_demo_switch")
        tap("health_open_weight")
        assertEquals(listOf(2, 1), listOf(scale, workouts))
        text(English.openWeight).assertIsDisplayed()
    }

    @Test @Config(qualifiers = ES) fun `spanish weight button label`() {
        show()
        button(Spanish.openWeight).performScrollTo().performClick()
        assertEquals(1, scale)
    }

    @Test @Config(qualifiers = EN) fun `a missing daily value is shown as missing, not as zero`() = missingValue(English)
    @Test @Config(qualifiers = ES) fun `spanish missing daily value`() = missingValue(Spanish)

    private fun missingValue(t: Texts) {
        val data = HealthData(
            HealthOrigin.DEVICE, zone,
            activity = listOf(DayActivity(today, steps = 3200, activeMinutes = null, activeKcal = 150.0)),
        )
        show(data)
        text(t.stepsLine.format(formatWhole(3200.0, t.locale), formatWhole(8000.0, t.locale)), substring = true).assertIsDisplayed()
        text(t.minutesMissing, substring = true).assertIsDisplayed()
        // Only the five series without a source stay pending.
        texts(t.pending).assertCountEquals(5)
    }

    // ---- Navigation ----

    @Test @Config(qualifiers = EN) fun `english detail pages open and go back`() = details(English)
    @Test @Config(qualifiers = ES) fun `spanish detail pages open and go back`() = details(Spanish)

    private fun details(t: Texts) {
        show()
        tap("health_demo_switch")
        compose.onNode(hasClickAction() and hasText(t.activity)).performScrollTo().performClick()
        text(t.week).assertIsDisplayed()
        button(t.back).performClick()
        texts(t.week).assertCountEquals(0)
        compose.onNode(hasClickAction() and hasText(t.sleep)).performScrollTo().performClick()
        text(t.inBed, substring = true).assertIsDisplayed()
        button(t.back).performClick()
        texts(t.inBed, substring = true).assertCountEquals(0)
    }

    // ---- Stored preferences ----

    @Test @Config(qualifiers = EN) fun `english hidden and moved cards survive reopening`() = layoutPersists(English)
    @Test @Config(qualifiers = ES) fun `spanish hidden and moved cards survive reopening`() = layoutPersists(Spanish)

    private fun layoutPersists(t: Texts) {
        show()
        tap("health_organize")
        tap("health_show_SPO2")
        repeat(3) { tap("health_up_SLEEP") }
        button(t.back).performClick()
        texts(t.spo2).assertCountEquals(0)
        assertSleepAboveActivity(t)

        reopen()
        texts(t.spo2).assertCountEquals(0)
        assertSleepAboveActivity(t)
        val stored = HealthLayout.decode(prefs.getString("card_layout", null))
        assertEquals(HealthCard.SLEEP, stored.order.first())
        assertEquals(setOf(HealthCard.SPO2), stored.hidden)

        // Showing it again is stored too.
        tap("health_organize")
        tap("health_show_SPO2")
        button(t.back).performClick()
        reopen()
        text(t.spo2).assertIsDisplayed()
    }

    private fun assertSleepAboveActivity(t: Texts) {
        val sleep = compose.onNodeWithText(t.sleep).getUnclippedBoundsInRoot().top
        val activity = compose.onNodeWithText(t.activity).getUnclippedBoundsInRoot().top
        assertTrue("sleep $sleep should be above activity $activity", sleep < activity)
    }

    @Test @Config(qualifiers = EN) fun `english goals edits are stored and reported`() = goalsPersist(English)
    @Test @Config(qualifiers = ES) fun `spanish goals edits are stored and reported`() = goalsPersist(Spanish)

    private fun goalsPersist(t: Texts) {
        show()
        tap("health_goals_edit")
        tap("health_goal_more_0")
        tap("health_goal_more_0")
        text(t.stepsGoal.format(formatWhole(9000.0, t.locale))).assertIsDisplayed()
        assertEquals(9000, prefs.getInt("goal_steps", -1))
        assertEquals(HealthGoals(steps = 9000), goalChanges.last())

        reopen()
        text(t.stepsGoal.format(formatWhole(9000.0, t.locale))).assertIsDisplayed()
        // Goals are limits, not data: demo mode keeps using them.
        tap("health_demo_switch")
        text(t.stepsGoal.format(formatWhole(9000.0, t.locale))).assertIsDisplayed()
    }

    @Test @Config(qualifiers = EN) fun `only goals and card layout are stored, never data or demo mode`() {
        show()
        tap("health_demo_switch")
        tap("health_goals_edit"); tap("health_goal_more_1")
        tap("health_organize"); tap("health_down_ACTIVITY")
        button(English.back).performClick()
        assertTrue(
            prefs.all.keys.toString(),
            prefs.all.keys.all { it in setOf("goal_steps", "goal_minutes", "goal_kcal", "card_layout") },
        )
        assertTrue(prefs.all.isNotEmpty())
        // Reopening starts in real mode: the demo switch is not remembered.
        reopen()
        texts(English.demoBanner).assertCountEquals(0)
        texts("DEMO").assertCountEquals(0)
        assertNull(prefs.all["demo"])
    }

    @Test @Config(qualifiers = EN) fun `english damaged preferences fall back to defaults`() = damaged(English)
    @Test @Config(qualifiers = ES) fun `spanish damaged preferences fall back to defaults`() = damaged(Spanish)

    private fun damaged(t: Texts) {
        prefs.edit()
            .putString("goal_steps", "abc") // wrong type
            .putInt("goal_minutes", 40)
            .putInt("goal_kcal", -3) // out of range
            .putString("card_layout", "@@;;")
            .commit()
        show()
        text(t.stepsGoal.format(formatWhole(8000.0, t.locale))).assertIsDisplayed()
        text(t.minutesGoal).assertIsDisplayed()
        text(t.kcalGoal).assertIsDisplayed()
        text(t.spo2).assertIsDisplayed()
    }

    @Test @Config(qualifiers = EN) fun `a caller can supply its own preferences`() {
        val memory = object : HealthPreferences {
            override var goals = HealthGoals(steps = 12_000)
            override var cardLayout: String? = HealthLayout(hidden = setOf(HealthCard.STRESS)).encode()
        }
        show(prefs = memory)
        text("Steps goal: " + formatWhole(12_000.0, Locale.UK)).assertIsDisplayed()
        texts("Stress").assertCountEquals(0)
        tap("health_goals_edit"); tap("health_goal_less_0")
        assertEquals(11_500, memory.goals.steps)
        assertTrue(prefs.all.isEmpty())
    }
}
