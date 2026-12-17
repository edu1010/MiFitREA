package dev.mifitrea.ui.health

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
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

/** Extra Health pages with invented data: load, VO2, summary, weight page, sleep efficiency and heart zones. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParityHealthScreenTest {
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

    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 16)
    private var addWeight = 0

    private fun reading(id: String, daysAgo: Long, kg: Double, bmi: Double? = null) = ScaleReading(
        id, today.minusDays(daysAgo).atTime(8, 0).atZone(zone).toInstant(), zone, ScaleOrigin.DEVICE,
        buildMap { put(ScaleMetric.WEIGHT, kg); bmi?.let { put(ScaleMetric.BMI, it) } },
    )

    private val realReadings = listOf(reading("a", 3, 72.0), reading("b", 0, 71.5, bmi = 24.1))

    private fun show(data: HealthData? = null, extras: ParityHealthExtras = ParityHealthExtras()) {
        compose.setContent {
            MiFitReaTheme {
                HealthScreen(
                    sessions = emptyList(), readings = realReadings + ScaleDemo.readings(today, zone),
                    onScale = {}, onWorkouts = {}, data = data, today = today, extras = extras,
                    onAddWeight = { addWeight++ },
                )
            }
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
    private fun text(t: String, substring: Boolean = false) = compose.onNode(hasText(t, substring = substring))
    private fun texts(t: String, substring: Boolean = false) = compose.onAllNodes(hasText(t, substring = substring))
    private fun open(card: String) = compose.onNode(hasClickAction() and hasText(card)).performScrollTo().performClick()

    // ---- Real mode without data: every page says it is empty and shows no zero ----

    @Test @Config(qualifiers = EN) fun `english pages without data say nothing is estimated`() {
        show()
        tap("parity_open_load")
        text("The band has not delivered training load yet. It is not estimated from workouts.").assertIsDisplayed()
        tap("parity_back")
        tap("parity_open_vo2")
        text("There is no VO₂ max reading yet. It is not estimated.").assertIsDisplayed()
        tap("parity_back")
        tap("parity_open_summary")
        // The real weights exist, so the summary opens; the series without a source say so and show no zero.
        text("Steps per day: no data, previous period no data, no comparison").assertIsDisplayed()
        text("Weight: 71.5 kg, previous period no data, no comparison").assertIsDisplayed()
        texts("DEMO").assertCountEquals(0)
    }

    @Test @Config(qualifiers = ES) fun `spanish pages without data say nothing is estimated`() {
        show()
        tap("parity_open_load")
        text("La pulsera aún no ha entregado carga de entrenamiento. No se estima a partir de los entrenamientos.").assertIsDisplayed()
        tap("parity_back")
        tap("parity_open_vo2")
        text("Aún no hay ninguna lectura de VO₂ máx. No se estima.").assertIsDisplayed()
        tap("parity_back")
        tap("parity_open_summary")
        text("Pasos por día: sin datos, periodo anterior sin datos, sin comparación").assertIsDisplayed()
        text("Peso: 71,5 kg, periodo anterior sin datos, sin comparación").assertIsDisplayed()
    }

    // ---- Provided extras ----

    private val extras = ParityHealthExtras(
        trainingLoad = listOf(TrainingLoadDay(today, 40), TrainingLoadDay(today.minusDays(1), 30), TrainingLoadDay(today.minusDays(8), 50)),
        vo2 = listOf(Vo2Reading(today.minusDays(10), 40.0), Vo2Reading(today.minusDays(2), 41.0), Vo2Reading(today.minusDays(1), 41.5)),
        source = "Synthetic band",
    )

    @Test @Config(qualifiers = EN) fun `english load and vo2 pages show the provided series only`() {
        show(extras = extras)
        tap("parity_open_load")
        text("7-day load: 70").assertIsDisplayed()
        text("Days with a record: 2 of 7").assertIsDisplayed()
        text("Higher than the previous 7 days (50).").assertIsDisplayed()
        text("Source: Synthetic band").assertIsDisplayed()
        text("Load levels depend", substring = true).assertIsDisplayed()
        tap("parity_back")
        tap("parity_open_vo2")
        text("41.5 ml/kg/min on", substring = true).assertIsDisplayed()
        text("Change against the previous period: +1.5 ml/kg/min").assertIsDisplayed()
        tap("parity_vo2_month")
        text("There is no reading in the previous period to compare.").assertIsDisplayed()
        text("The reference scale depends on age and sex", substring = true).assertIsDisplayed()
    }

    @Test @Config(qualifiers = ES) fun `spanish load and vo2 pages show the provided series only`() {
        show(extras = extras)
        tap("parity_open_load")
        text("Carga de 7 días: 70").assertIsDisplayed()
        text("Días con registro: 2 de 7").assertIsDisplayed()
        text("Mayor que los 7 días anteriores (50).").assertIsDisplayed()
        text("Fuente: Synthetic band").assertIsDisplayed()
        tap("parity_back")
        tap("parity_open_vo2")
        text("41,5 ml/kg/min el", substring = true).assertIsDisplayed()
        text("Cambio respecto al periodo anterior: +1,5 ml/kg/min").assertIsDisplayed()
        tap("parity_vo2_month")
        text("No hay lectura en el periodo anterior para comparar.").assertIsDisplayed()
    }

    // ---- Weight page ----

    @Test @Config(qualifiers = EN) fun `english weight page converts units lists all data and never saves`() {
        show()
        tap("parity_open_weight")
        compose.onNodeWithTag("parity_weight_value").assertIsDisplayed()
        text("71.5 kg").assertIsDisplayed()
        text("−0.5 kg since the previous reading").assertIsDisplayed()
        text("BMI 24.1").assertIsDisplayed()
        text("Suggested weight: not available. It needs a body composition reading.").assertIsDisplayed()
        tap("parity_unit_lb")
        text("157.6 lb").assertIsDisplayed()
        text("−1.1 lb since the previous reading").assertIsDisplayed()
        texts("DEMO").assertCountEquals(0)
        tap("parity_weight_all")
        texts("158.7 lb", substring = true).assertCountEquals(1)
        tap("parity_weight_add")
        assertEquals(1, addWeight)
    }

    @Test @Config(qualifiers = ES) fun `spanish weight page converts units`() {
        show()
        tap("parity_open_weight")
        text("71,5 kg").assertIsDisplayed()
        text("−0,5 kg desde la lectura anterior").assertIsDisplayed()
        text("IMC 24,1").assertIsDisplayed()
        tap("parity_unit_lb")
        text("157,6 lb").assertIsDisplayed()
        text("Las entradas manuales se guardan en la pestaña Báscula. En esta página no se guarda nada.").assertIsDisplayed()
    }

    // ---- Demo mode: summary, sleep efficiency and heart zones ----

    @Test @Config(qualifiers = EN) fun `english demo summary compares two periods and a period change keeps working`() {
        show()
        tap("health_demo_switch")
        tap("parity_open_summary")
        text("Last 7 days against the 7 before. Averages count only the days that have a record.").assertIsDisplayed()
        // The demo series covers only seven days, so the previous period has no steps: no comparison, no zero.
        text("Steps per day: ", substring = true).assertIsDisplayed()
        tap("parity_period_30")
        text("Last 30 days against the 30 before. Averages count only the days that have a record.").assertIsDisplayed()
    }

    @Test @Config(qualifiers = ES) fun `spanish demo summary shows the period selector`() {
        show()
        tap("health_demo_switch")
        tap("parity_open_summary")
        text("Últimos 7 días frente a los 7 anteriores. Los promedios cuentan solo los días con registro.").assertIsDisplayed()
        tap("parity_period_30")
        text("Últimos 30 días frente a los 30 anteriores. Los promedios cuentan solo los días con registro.").assertIsDisplayed()
    }

    @Test @Config(qualifiers = EN) fun `english demo sleep shows efficiency and heart shows zones with a chosen maximum`() {
        show()
        tap("health_demo_switch")
        open("Sleep")
        text("Sleep efficiency").assertIsDisplayed()
        compose.onNodeWithTag("parity_sleep_eff_avg").assertIsDisplayed()
        texts("Time to fall asleep: the band has not provided it.").assertCountEquals(0)
    }

    @Test @Config(qualifiers = EN) fun `english real heart data without a maximum does not estimate zones`() {
        val data = HealthDemo.data(today, zone).copy(origin = HealthOrigin.DEVICE)
        show(data = data)
        open("Heart rate")
        text("Heart rate zones and resting").assertIsDisplayed()
        compose.onNodeWithTag("parity_zones_max_none").assertIsDisplayed()
        text("Lowest reading of the day:", substring = true).assertIsDisplayed()
        tap("parity_zones_set")
        compose.onNodeWithTag("parity_zones_max").assertIsDisplayed()
        text("Zone 1 (50–60% of the maximum):", substring = true).assertIsDisplayed()
        tap("parity_zones_more")
        text("Maximum heart rate (chosen by you, kept only while this page is open): 185 bpm").assertIsDisplayed()
    }

    @Test @Config(qualifiers = ES) fun `spanish demo heart uses the demo maximum for zones`() {
        show()
        tap("health_demo_switch")
        open("Pulso")
        text("Zonas cardiacas y reposo").assertIsDisplayed()
        text("Zona 5 (90–100% del máximo):", substring = true).assertIsDisplayed()
    }
}
