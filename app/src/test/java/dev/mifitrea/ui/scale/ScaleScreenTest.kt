package dev.mifitrea.ui.scale

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf

// Tall window: every item of the lazy lists is composed and can be counted.
private const val EN = "en-rGB-w411dp-h6000dp"
private const val ES = "es-rES-w411dp-h6000dp"

private val MADRID = ZoneId.of("Europe/Madrid")
private val TODAY = LocalDate.of(2026, 12, 16)

/** Literal expected texts, so a missing or changed translation fails the test. */
private class Texts(
    val locale: Locale,
    val demoStrip: String,
    val demoSwitch: String,
    val emptyTitle: String,
    val bluetoothPending: String,
    val openReport: String,
    val openTrends: String,
    val allRecords: String,
    val addManual: String,
    val openGoal: String,
    val openSettings: String,
    val openGuide: String,
    val back: String,
    val reportTitle: String,
    val reportCount25: String,
    val reportCount4: String,
    val reportCount2: String,
    val notAvailable: String,
    val bmiName: String,
    val bmiBandNormal: String,
    val bmiBandOverweight: String,
    val fatName: String,
    val fatBandsTitle: String,
    val deviceOrigin: String,
    val demoOrigin: String,
    val kg: String,
    val lb: String,
    val metrics: List<String>,
    val modes: List<String>,
    val unitSetting: String,
    val poundsName: String,
    val kilogramsName: String,
    val confirm: String,
    val cancel: String,
    val save: String,
    val weightLabelKg: String,
    val weightLabelLb: String,
    val heightLabel: String,
    val errEmpty: String,
    val errNumber: String,
    val errWeightRange: String,
    val errHeightRange: String,
    val waiting: String,
    val saved: String,
    val demoBlocked: String,
    val period: Triple<String, String, String>,
    val previous: String,
    val next: String,
    val previousPoint: String,
    val nextPoint: String,
    val changesTitle: String,
    val periodEmpty: String,
    val goLatest: String,
    val goalField: String,
    val goalSave: String,
    val goalRemove: String,
    val goalNone: String,
    val goalError: String,
    val goalProgress: String,
    val guideQuestion: String,
    val guideAnswer: String,
    val thisMonth: String,
    val lastMonth: String,
    val goalCurrent: (String) -> String,
    val goalRemaining: (String) -> String,
)

private val Spanish = Texts(
    locale = Locale.forLanguageTag("es-ES"),
    demoStrip = "DEMO · datos inventados",
    demoSwitch = "Mostrar ejemplos DEMO",
    emptyTitle = "Aún no hay pesadas",
    bluetoothPending = "Bluetooth pendiente",
    openReport = "Ver informe",
    openTrends = "Tendencias",
    allRecords = "Todos los registros",
    addManual = "Añadir una pesada",
    openGoal = "Objetivo",
    openSettings = "Ajustes y unidades",
    openGuide = "Guía",
    back = "Volver",
    reportTitle = "Informe corporal",
    reportCount25 = "25 de 25 indicadores disponibles",
    reportCount4 = "4 de 25 indicadores disponibles",
    reportCount2 = "2 de 25 indicadores disponibles",
    notAvailable = "No disponible",
    bmiName = "IMC",
    bmiBandNormal = "Franja actual: Peso normal",
    bmiBandOverweight = "Franja actual: Sobrepeso",
    fatName = "Grasa corporal",
    fatBandsTitle = "Rangos de grasa",
    deviceOrigin = "Báscula",
    demoOrigin = "DEMO · inventado",
    kg = "kg",
    lb = "lb",
    metrics = listOf(
        "Peso", "Pulso", "IMC", "Puntuación", "Masa de agua", "Agua", "Grasa corporal", "Masa grasa",
        "Masa de proteína", "Proteína", "Masa muscular", "Músculo", "Mineral óseo (masa)", "Mineral óseo",
        "Grasa visceral", "Metabolismo basal", "Peso sin grasa", "Tipo corporal", "Relación cintura-cadera",
        "Edad corporal", "Músculo esquelético", "Ajuste de peso", "Ajuste de músculo", "Ajuste de grasa",
        "Peso de referencia",
    ),
    modes = listOf("Medición", "Modo bebé", "Equilibrio", "Visitantes", "Pesadas hechas sin conexión"),
    unitSetting = "Unidad de peso",
    poundsName = "Libras (lb)",
    kilogramsName = "Kilogramos (kg)",
    confirm = "Confirmar",
    cancel = "Cancelar",
    save = "Guardar",
    weightLabelKg = "Peso (kg)",
    weightLabelLb = "Peso (lb)",
    heightLabel = "Altura en cm (opcional)",
    errEmpty = "Introduce un peso.",
    errNumber = "Usa cifras y una sola marca decimal.",
    errWeightRange = "Entre 2,0 y 300,0 kg.",
    errHeightRange = "Entre 50 y 250 cm.",
    waiting = "Esperando confirmación",
    saved = "Guardada: la pesada está en tus lecturas.",
    demoBlocked = "Desactiva los ejemplos DEMO para añadir una pesada real.",
    period = Triple("Día", "Semana", "Mes"),
    previous = "Anterior",
    next = "Siguiente",
    previousPoint = "Punto anterior",
    nextPoint = "Punto siguiente",
    changesTitle = "Cambio en el periodo",
    periodEmpty = "No hay lecturas en este periodo.",
    goLatest = "Ir a la última lectura",
    goalField = "Objetivo (kg)",
    goalSave = "Guardar objetivo",
    goalRemove = "Quitar objetivo",
    goalNone = "No hay objetivo definido.",
    goalError = "Introduce un peso dentro de un rango plausible.",
    goalProgress = "Progreso",
    guideQuestion = "¿Dónde está mi historial?",
    guideAnswer = "En Todos los registros, agrupado por día. Las varias pesadas de un día se conservan, cada una con su hora. Los pesos iguales nunca se fusionan.",
    thisMonth = "Diciembre 2026",
    lastMonth = "Noviembre 2026",
    goalCurrent = { "Objetivo: $it" },
    goalRemaining = { "Faltan $it para el objetivo" },
)

private val English = Texts(
    locale = Locale.UK,
    demoStrip = "DEMO · invented data",
    demoSwitch = "Show DEMO examples",
    emptyTitle = "No weighings yet",
    bluetoothPending = "Bluetooth pending",
    openReport = "View report",
    openTrends = "Trends",
    allRecords = "All records",
    addManual = "Add a weighing",
    openGoal = "Target",
    openSettings = "Settings and units",
    openGuide = "Guide",
    back = "Back",
    reportTitle = "Body report",
    reportCount25 = "25 of 25 indicators available",
    reportCount4 = "4 of 25 indicators available",
    reportCount2 = "2 of 25 indicators available",
    notAvailable = "Not available",
    bmiName = "BMI",
    bmiBandNormal = "Current band: Normal weight",
    bmiBandOverweight = "Current band: Overweight",
    fatName = "Body fat",
    fatBandsTitle = "Fat ranges",
    deviceOrigin = "Scale",
    demoOrigin = "DEMO · invented",
    kg = "kg",
    lb = "lb",
    metrics = listOf(
        "Weight", "Heart rate", "BMI", "Score", "Water mass", "Water", "Body fat", "Fat mass",
        "Protein mass", "Protein", "Muscle mass", "Muscle", "Bone mineral mass", "Bone mineral",
        "Visceral fat", "Basal metabolism", "Lean body mass", "Body type", "Waist-hip ratio",
        "Body age", "Skeletal muscle", "Weight adjustment", "Muscle adjustment", "Fat adjustment",
        "Reference weight",
    ),
    modes = listOf("Measurement", "Baby mode", "Balance", "Visitors", "Weighings made without a connection"),
    unitSetting = "Weight unit",
    poundsName = "Pounds (lb)",
    kilogramsName = "Kilograms (kg)",
    confirm = "Confirm",
    cancel = "Cancel",
    save = "Save",
    weightLabelKg = "Weight (kg)",
    weightLabelLb = "Weight (lb)",
    heightLabel = "Height in cm (optional)",
    errEmpty = "Enter a weight.",
    errNumber = "Use digits and one decimal mark.",
    errWeightRange = "Between 2.0 and 300.0 kg.",
    errHeightRange = "Between 50 and 250 cm.",
    waiting = "Waiting for confirmation",
    saved = "Saved: the weighing is in your readings.",
    demoBlocked = "Turn off the DEMO examples to add a real weighing.",
    period = Triple("Day", "Week", "Month"),
    previous = "Previous",
    next = "Next",
    previousPoint = "Previous point",
    nextPoint = "Next point",
    changesTitle = "Change in the period",
    periodEmpty = "No readings in this period.",
    goLatest = "Go to the latest reading",
    goalField = "Target (kg)",
    goalSave = "Save target",
    goalRemove = "Remove target",
    goalNone = "No target set.",
    goalError = "Enter a weight within a plausible range.",
    goalProgress = "Progress",
    guideQuestion = "Where is my history?",
    guideAnswer = "In All records, grouped by day. Several weighings of one day are kept, each with its own time. Equal weights are never merged.",
    thisMonth = "December 2026",
    lastMonth = "November 2026",
    goalCurrent = { "Target: $it" },
    goalRemaining = { "$it left to the target" },
)

/**
 * ScaleScreen end to end on invented readings: demo and real data, indicator report, trends,
 * records, units, target, guide, manual entry and navigation. Expected texts are written literally.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScaleScreenTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("scale_ui", Context.MODE_PRIVATE)

    private val demoReadings = ScaleDemo.readings(TODAY, MADRID)

    /** A scale reading with only a few values, as a real one may be. */
    private val realDevice = ScaleReading(
        id = "real-device-1",
        at = Instant.parse("2026-12-10T06:30:00Z"),
        zone = MADRID,
        origin = ScaleOrigin.DEVICE,
        values = mapOf(ScaleMetric.WEIGHT to 80.0, ScaleMetric.BMI to 27.0, ScaleMetric.FAT_PERCENT to 25.0),
        bodyType = "C",
    )

    private var readings by mutableStateOf<List<ScaleReading>>(emptyList())
    private var demo by mutableStateOf(false)
    private val demoCalls = mutableListOf<Boolean>()
    private val manualCalls = mutableListOf<Pair<Double, Double?>>()

    private fun show(list: List<ScaleReading>, demoMode: Boolean) {
        readings = list
        demo = demoMode
        compose.setContent {
            MiFitReaTheme {
                ScaleScreen(readings, demo, { demoCalls += it; demo = it }, { kg, cm -> manualCalls += kg to cm })
            }
        }
    }

    // ---- Helpers ----

    private fun click(label: String, index: Int = 0) {
        // Prefer the node that carries the click action; fall back to the text node.
        val clickable = hasText(label) and hasClickAction()
        val matcher = if (count(clickable) > 0) clickable else hasText(label)
        val node = compose.onAllNodes(matcher)[index]
        // Dialog content has no scrollable parent to scroll in.
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    private fun shown(label: String) {
        val node = compose.onNode(hasText(label))
        runCatching { node.performScrollTo() }
        node.assertIsDisplayed()
    }

    private fun shownOnce(label: String) {
        compose.onAllNodes(hasText(label))[0].assertIsDisplayed()
    }

    private fun count(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().size

    private fun absent(label: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(label, substring = substring)).assertCountEquals(0)

    private fun type(label: String, text: String) {
        val field = compose.onNode(hasSetTextAction() and hasText(label))
        field.performScrollTo()
        field.performTextReplacement(text)
    }

    private fun fmt(t: Texts, value: Double, digits: Int = 1): String = String.format(t.locale, "%.${digits}f", value)

    private fun weightText(t: Texts, kg: Double) = "${fmt(t, kg)} ${t.kg}"

    private fun poundsText(t: Texts, kg: Double) = "${fmt(t, kg / 0.45359237)} ${t.lb}"

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun texts(substring: String): List<String> =
        compose.onAllNodes(hasText(substring, substring = true)).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { text -> text.text } }
            .filter { it.contains(substring) }

    private fun clock(t: Texts, at: Instant) =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(t.locale).format(at.atZone(MADRID))

    // ---- Home: real and demo data ----

    @Test @Config(qualifiers = ES) fun `spanish empty real home is honest about Bluetooth and has no demo mark`() = emptyHome(Spanish)

    @Test @Config(qualifiers = EN) fun `english empty real home is honest about Bluetooth and has no demo mark`() = emptyHome(English)

    private fun emptyHome(t: Texts) {
        show(emptyList(), demoMode = false)
        shown(t.bluetoothPending)
        shown(t.emptyTitle)
        absent(t.demoStrip)
        compose.onNode(hasText(t.openReport) and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText(t.openTrends) and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText(t.addManual) and hasClickAction()).assertIsEnabled()
        // Special modes need the scale: listed, never offered as actions.
        t.modes.forEach {
            shown(it)
            compose.onAllNodes(hasText(it) and hasClickAction()).assertCountEquals(0)
        }
    }

    @Test @Config(qualifiers = ES) fun `spanish demo home shows the latest invented weighing and its strip`() = demoHome(Spanish)

    @Test @Config(qualifiers = EN) fun `english demo home shows the latest invented weighing and its strip`() = demoHome(English)

    private fun demoHome(t: Texts) {
        show(demoReadings, demoMode = true)
        compose.onAllNodes(hasText(t.demoStrip)).assertCountEquals(1)
        val last = demoReadings.last()
        val previous = demoReadings[demoReadings.size - 2]
        shown(weightText(t, last.values.getValue(ScaleMetric.WEIGHT)))
        val delta = last.values.getValue(ScaleMetric.WEIGHT) - previous.values.getValue(ScaleMetric.WEIGHT)
        assertTrue(delta < 0)
        // The difference carries its sign and the date of the earlier weighing.
        assertTrue(texts("${fmt(t, delta)} ${t.kg}").isNotEmpty())
        shown(weightText(t, last.values.getValue(ScaleMetric.BMI)).replace(t.kg, "kg/m²"))
        absent(t.emptyTitle)
        compose.onNode(hasText(t.addManual) and hasClickAction()).assertIsEnabled()
        // A reading that stays in memory is never presented as coming from the scale.
        assertEquals(setOf(ScaleOrigin.DEMO), demoReadings.map { it.origin }.toSet())
    }

    @Test @Config(qualifiers = ES) fun `spanish demo and real readings are never mixed`() = noMixing(Spanish)

    @Test @Config(qualifiers = EN) fun `english demo and real readings are never mixed`() = noMixing(English)

    private fun noMixing(t: Texts) {
        val realManual = ScaleReading.manual("real-manual-1", Instant.parse("2026-12-12T07:00:00Z"), MADRID, 72.4, 175.0)
        show(demoReadings + realDevice + realManual, demoMode = false)
        absent(t.demoStrip)
        shown(weightText(t, 72.4)) // the latest real weighing, by time
        absent(weightText(t, 80.0))
        absent(weightText(t, demoReadings.last().values.getValue(ScaleMetric.WEIGHT)))
        // The real list has two readings and no demo origin.
        click(t.allRecords)
        shown("${clock(t, realManual.at)} · ${weightText(t, 72.4)}")
        shown("${clock(t, realDevice.at)} · ${weightText(t, 80.0)}")
        absent(t.demoOrigin, substring = true)
        pressBack()

        compose.runOnUiThread { demo = true }
        compose.waitForIdle()
        compose.onAllNodes(hasText(t.demoStrip)).assertCountEquals(1)
        shown(weightText(t, demoReadings.last().values.getValue(ScaleMetric.WEIGHT)))
        absent(weightText(t, 72.4))
    }

    @Test @Config(qualifiers = ES) fun `spanish demo switch reports the new value and resets navigation`() = demoSwitch(Spanish)

    @Test @Config(qualifiers = EN) fun `english demo switch reports the new value and resets navigation`() = demoSwitch(English)

    private fun demoSwitch(t: Texts) {
        show(demoReadings + realDevice, demoMode = false)
        click(t.openGuide)
        shown(t.guideQuestion)
        pressBack()
        compose.onNode(hasText(t.demoSwitch)).performScrollTo().performClick()
        assertEquals(listOf(true), demoCalls)
        compose.waitForIdle()
        shown(t.demoStrip)
        compose.onNode(hasText(t.demoSwitch)).performScrollTo().performClick()
        assertEquals(listOf(true, false), demoCalls)
        compose.waitForIdle()
        absent(t.demoStrip)

        // Changing kind from an inner screen returns to the start.
        click(t.openGuide)
        compose.runOnUiThread { demo = true }
        compose.waitForIdle()
        shown(t.demoSwitch)
        absent(t.guideQuestion)
    }

    // ---- Report of the 25 indicators ----

    @Test @Config(qualifiers = ES) fun `spanish report lists the 25 indicators of the demo weighing`() = fullReport(Spanish)

    @Test @Config(qualifiers = EN) fun `english report lists the 25 indicators of the demo weighing`() = fullReport(English)

    private fun fullReport(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.openReport)
        shown(t.reportTitle)
        shown(t.demoStrip)
        shown(t.reportCount25)
        assertEquals(25, t.metrics.size)
        t.metrics.forEach { name ->
            assertTrue("missing indicator $name", count(hasText(name)) >= 1)
        }
        // Spot values of different kinds, in the language of the test.
        shown("82")
        shown("6")
        shown(fmt(t, 0.82, 2))
        shown("B")
        compose.onAllNodes(hasText(t.notAvailable)).assertCountEquals(0)
        // Only the BMI is worked out by the app.
        assertEquals(1, count(hasText(if (t.locale.language == "es") "Calculado por la app a partir de otros valores" else "Calculated by the app from other values")))
    }

    @Test @Config(qualifiers = ES) fun `spanish report of a sparse real weighing never invents values`() = sparseReport(Spanish)

    @Test @Config(qualifiers = EN) fun `english report of a sparse real weighing never invents values`() = sparseReport(English)

    private fun sparseReport(t: Texts) {
        show(listOf(realDevice), demoMode = false)
        click(t.openReport)
        shown(t.reportTitle)
        absent(t.demoStrip)
        shown(t.reportCount4)
        shown(t.deviceOrigin)
        compose.onAllNodes(hasText(t.notAvailable)).assertCountEquals(21)
        shown("C")
        shown("${fmt(t, 27.0)} kg/m²")
        absent("${fmt(t, 0.0)} ${t.kg}")
    }

    @Test @Config(qualifiers = ES) fun `spanish sparse demo day reports two indicators`() = sparseDemoDay(Spanish)

    @Test @Config(qualifiers = EN) fun `english sparse demo day reports two indicators`() = sparseDemoDay(English)

    private fun sparseDemoDay(t: Texts) {
        show(demoReadings, demoMode = true)
        val sparse = demoReadings.single { it.id == "example-2026-12-13" }
        click(t.allRecords)
        val row = "${clock(t, sparse.at)} · ${weightText(t, sparse.values.getValue(ScaleMetric.WEIGHT))}"
        click(row)
        shown(t.reportCount2)
        assertEquals(23, count(hasText(t.notAvailable)))
    }

    @Test @Config(qualifiers = ES) fun `spanish indicator detail classifies the BMI and explains the fat`() = detail(Spanish)

    @Test @Config(qualifiers = EN) fun `english indicator detail classifies the BMI and explains the fat`() = detail(English)

    private fun detail(t: Texts) {
        show(listOf(realDevice), demoMode = false)
        click(t.openReport)
        click(t.bmiName)
        shown(t.bmiBandOverweight)
        absent(t.bmiBandNormal)
        pressBack()
        shown(t.reportTitle)
        click(t.fatName)
        shown(t.fatBandsTitle)
        // Navigation back to the start passes through the report.
        click(t.back)
        shown(t.reportTitle)
        click(t.back)
        shownOnce(t.openReport)
        absent(t.reportTitle)
    }

    @Test @Config(qualifiers = ES) fun `spanish demo BMI of 23 is in the normal band`() = normalBand(Spanish)

    @Test @Config(qualifiers = EN) fun `english demo BMI of 23 is in the normal band`() = normalBand(English)

    private fun normalBand(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.openReport)
        click(t.bmiName)
        shown(t.bmiBandNormal)
    }

    // ---- Trends ----

    @Test @Config(qualifiers = ES) fun `spanish trends select points and move through periods`() = trends(Spanish)

    @Test @Config(qualifiers = EN) fun `english trends select points and move through periods`() = trends(English)

    private fun trends(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.openTrends)
        shown(t.demoStrip)
        // Week by default, ending on the latest reading: nothing later to go to.
        compose.onNode(hasText(t.next) and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText(t.previous) and hasClickAction()).assertIsEnabled()
        shown(t.changesTitle)

        val selected = texts("(${t.demoOrigin})")
        assertEquals(1, selected.size)
        val latestWeight = demoReadings.last().values.getValue(ScaleMetric.WEIGHT)
        assertTrue(selected.single(), selected.single().contains(weightText(t, latestWeight)))
        compose.onNode(hasText(t.nextPoint) and hasClickAction()).assertIsNotEnabled()

        click(t.previousPoint)
        val earlier = texts("(${t.demoOrigin})").single()
        assertNotEquals(selected.single(), earlier)
        // The week holds readings of 16, 15, 13, 12 and 11 December: the one before is the 15th.
        val dayBefore = demoReadings[demoReadings.size - 2].values.getValue(ScaleMetric.WEIGHT)
        assertTrue(earlier, earlier.contains(weightText(t, dayBefore)))
        compose.onNode(hasText(t.nextPoint) and hasClickAction()).assertIsEnabled()
        click(t.nextPoint)
        assertEquals(selected.single(), texts("(${t.demoOrigin})").single())

        // A day has one reading and no change to report.
        click(t.period.first)
        absent(t.changesTitle)
        compose.onNode(hasText(t.previousPoint) and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText(t.nextPoint) and hasClickAction()).assertIsNotEnabled()
        click(t.period.third)
        shown(t.thisMonth)
        shown(t.changesTitle)
        click(t.previous)
        shown(t.lastMonth)
        compose.onNode(hasText(t.next) and hasClickAction()).assertIsEnabled()
    }

    @Test @Config(qualifiers = ES) fun `spanish trends of another indicator and an empty period`() = trendsOther(Spanish)

    @Test @Config(qualifiers = EN) fun `english trends of another indicator and an empty period`() = trendsOther(English)

    private fun trendsOther(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.openTrends)
        click(t.period.third)
        click(t.fatName)
        val fat = demoReadings.last().values.getValue(ScaleMetric.FAT_PERCENT)
        assertTrue(texts("(${t.demoOrigin})").single().contains("${fmt(t, fat)} %"))
        // Navigation stops at the first month with data: November 1st is before the oldest reading.
        click(t.previous)
        shown(t.lastMonth)
        compose.onNode(hasText(t.previous) and hasClickAction()).assertIsNotEnabled()

        // The demo has no weighing on 14 December: that day is an empty period.
        click(t.period.first)
        shown(t.demoStrip)
        click(t.previous) // 15 December
        absent(t.periodEmpty)
        click(t.previous) // 14 December
        shown(t.periodEmpty)
        absent(t.changesTitle)
        compose.onAllNodes(hasText(t.previousPoint)).assertCountEquals(0)
        click(t.goLatest)
        absent(t.periodEmpty)
        compose.onNode(hasText(t.next) and hasClickAction()).assertIsNotEnabled()
    }

    @Test @Config(qualifiers = ES) fun `spanish all records are grouped by day and open the report`() = records(Spanish)

    @Test @Config(qualifiers = EN) fun `english all records are grouped by day and open the report`() = records(English)

    private fun records(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.allRecords)
        // 42 days with a reading on all but every fourth day.
        assertEquals(32, demoReadings.size)
        assertEquals(32, count(hasText("${t.demoOrigin} · ", substring = true)))
        // Several days round to the same weight at the same time of day, so the row is picked by
        // position: the list is newest first and the report must carry the date of that day.
        click(clockRowOfLatest(t))
        shown(t.reportTitle)
        shown(t.reportCount25)
        shown(dateTime(t, demoReadings.last().at))
        pressBack()
        shownOnce(clockRowOfLatest(t))
        assertTrue(count(hasText(clockRowOfLatest(t))) >= 1)
    }

    private fun dateTime(t: Texts, at: Instant): String {
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(t.locale).format(at.atZone(MADRID))
        return "$date, ${clock(t, at)}"
    }

    private fun clockRowOfLatest(t: Texts): String {
        val latest = demoReadings.last()
        return "${clock(t, latest.at)} · ${weightText(t, latest.values.getValue(ScaleMetric.WEIGHT))}"
    }

    // ---- Accessibility of the records ----

    /** The click action of a record card must sit on the node that carries its text. */
    @Test @Config(qualifiers = EN)
    fun `record rows expose their text on the clickable node`() {
        show(demoReadings, demoMode = true)
        click(English.allRecords)
        assertEquals(32, count(hasText("${English.demoOrigin} · ", substring = true) and hasClickAction()))
        // Equal rows (same time, same rounded weight) open the first one: the most recent.
        val row = clockRowOfLatest(English)
        assertTrue(count(hasText(row) and hasClickAction()) >= 2)
        click(row)
        shown(English.reportTitle)
        shown(dateTime(English, demoReadings.last().at))
    }

    // ---- Units ----

    @Test @Config(qualifiers = ES) fun `spanish unit change applies everywhere and is remembered`() = units(Spanish)

    @Test @Config(qualifiers = EN) fun `english unit change applies everywhere and is remembered`() = units(English)

    private fun units(t: Texts) {
        show(demoReadings, demoMode = true)
        val kg = demoReadings.last().values.getValue(ScaleMetric.WEIGHT)
        shown(weightText(t, kg))
        click(t.openSettings)
        shown(t.kilogramsName)

        // Cancelling keeps kilograms and stores nothing.
        click(t.unitSetting)
        click(t.poundsName)
        click(t.cancel)
        shown(t.kilogramsName)
        assertNull(prefs.getString("unit", null))

        click(t.unitSetting)
        click(t.poundsName)
        click(t.confirm)
        shown(t.poundsName)
        assertEquals("LB", prefs.getString("unit", null))
        pressBack()
        shown(poundsText(t, kg))
        absent(weightText(t, kg))

        // Pounds are also the unit of the report and of manual entry.
        click(t.openReport)
        shown(poundsText(t, demoReadings.last().values.getValue(ScaleMetric.WEIGHT)))
        pressBack()
        click(t.addManual)
        shown(t.weightLabelLb)
    }

    @Test @Config(qualifiers = ES) fun `spanish stored unit is used on opening`() = storedUnit(Spanish)

    @Test @Config(qualifiers = EN) fun `english stored unit is used on opening`() = storedUnit(English)

    private fun storedUnit(t: Texts) {
        prefs.edit().putString("unit", "LB").commit()
        show(demoReadings, demoMode = true)
        shown(poundsText(t, demoReadings.last().values.getValue(ScaleMetric.WEIGHT)))
    }

    // ---- Manual entry ----

    @Test @Config(qualifiers = ES) fun `spanish manual entry rejects bad input and sends nothing`() = manualInvalid(Spanish)

    @Test @Config(qualifiers = EN) fun `english manual entry rejects bad input and sends nothing`() = manualInvalid(English)

    private fun errorShown(text: String) =
        assertTrue(text, compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

    private fun manualInvalid(t: Texts) {
        show(emptyList(), demoMode = false)
        click(t.addManual)
        click(t.save)
        errorShown(t.errEmpty)

        type(t.weightLabelKg, "abc")
        click(t.save)
        errorShown(t.errNumber)

        type(t.weightLabelKg, "1")
        click(t.save)
        errorShown(t.errWeightRange)

        type(t.weightLabelKg, "72,4")
        type(t.heightLabel, "20")
        click(t.save)
        errorShown(t.errHeightRange)
        assertTrue(manualCalls.isEmpty())
        absent(t.waiting)
    }

    @Test @Config(qualifiers = ES) fun `spanish valid manual entry waits for the updated state before claiming success`() = manualValid(Spanish)

    @Test @Config(qualifiers = EN) fun `english valid manual entry waits for the updated state before claiming success`() = manualValid(English)

    private fun manualValid(t: Texts) {
        show(listOf(realDevice), demoMode = false)
        click(t.addManual)
        type(t.weightLabelKg, "72,4")
        type(t.heightLabel, "175")
        click(t.save)
        assertEquals(listOf(72.4 to 175.0), manualCalls)
        // The container has not confirmed anything yet.
        shown(t.waiting)
        absent(t.saved)

        val added = ScaleReading.manual("manual-new", Instant.parse("2026-12-18T08:00:00Z"), MADRID, 72.4, 175.0)
        compose.runOnUiThread { readings = readings + added }
        compose.waitForIdle()
        shown(t.saved)
        absent(t.waiting)
        // The BMI worked out from the typed height is 72.4 / 1.75² = 23.6.
        click(if (t.locale.language == "es") "Ver pesada" else "View weighing")
        shown(t.reportTitle)
        shown("${fmt(t, 72.4 / (1.75 * 1.75))} kg/m²")
        shown(t.reportCount2)
    }

    @Test @Config(qualifiers = ES) fun `spanish manual entry in pounds is stored in kilograms`() = manualPounds(Spanish)

    @Test @Config(qualifiers = EN) fun `english manual entry in pounds is stored in kilograms`() = manualPounds(English)

    private fun manualPounds(t: Texts) {
        prefs.edit().putString("unit", "LB").commit()
        show(emptyList(), demoMode = false)
        click(t.addManual)
        type(t.weightLabelLb, "160")
        click(t.save)
        assertEquals(1, manualCalls.size)
        assertEquals(72.57, manualCalls.single().first, 0.01)
        assertNull(manualCalls.single().second)
    }

    @Test @Config(qualifiers = ES) fun `spanish manual entry is disabled while demo examples are shown`() = manualDemo(Spanish)

    @Test @Config(qualifiers = EN) fun `english manual entry is disabled while demo examples are shown`() = manualDemo(English)

    private fun manualDemo(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.addManual)
        shown(t.demoBlocked)
        compose.onNode(hasText(t.save) and hasClickAction()).assertIsNotEnabled()
        assertTrue(manualCalls.isEmpty())
    }

    // ---- Target ----

    @Test @Config(qualifiers = ES) fun `spanish target is validated, shown with progress and kept apart for demo`() = goal(Spanish)

    @Test @Config(qualifiers = EN) fun `english target is validated, shown with progress and kept apart for demo`() = goal(English)

    private fun goal(t: Texts) {
        show(demoReadings, demoMode = true)
        click(t.openGoal)
        shown(t.goalNone)
        type(t.goalField, "5000")
        click(t.goalSave)
        errorShown(t.goalError)
        assertNull(prefs.getString("goal_kg_demo", null))

        type(t.goalField, "66")
        click(t.goalSave)
        shown(t.goalCurrent("${fmt(t, 66.0)} ${t.kg}"))
        assertEquals(66.0, prefs.getString("goal_kg_demo", null)!!.toDouble(), 1e-9)
        assertNull(prefs.getString("goal_kg", null))
        shown(t.goalProgress)
        val remaining = demoReadings.last().values.getValue(ScaleMetric.WEIGHT) - 66.0
        shown(t.goalRemaining("${fmt(t, remaining)} ${t.kg}"))

        click(t.goalRemove)
        shown(t.goalNone)
        assertNull(prefs.getString("goal_kg_demo", null))
    }

    // ---- Guide and navigation ----

    @Test @Config(qualifiers = ES) fun `spanish guide answers open on request`() = guide(Spanish)

    @Test @Config(qualifiers = EN) fun `english guide answers open on request`() = guide(English)

    private fun guide(t: Texts) {
        show(emptyList(), demoMode = false)
        click(t.openGuide)
        shown(t.guideQuestion)
        absent(t.guideAnswer)
        click(t.guideQuestion)
        shown(t.guideAnswer)
        click(t.guideQuestion)
        absent(t.guideAnswer)
    }

    @Test @Config(qualifiers = ES) fun `spanish back button and system back both return to the start`() = backNavigation(Spanish)

    @Test @Config(qualifiers = EN) fun `english back button and system back both return to the start`() = backNavigation(English)

    private fun backNavigation(t: Texts) {
        show(demoReadings, demoMode = true)
        // The start has no back button.
        compose.onAllNodes(hasText(t.back) and hasClickAction()).assertCountEquals(0)
        click(t.openTrends)
        click(t.allRecords)
        shown(t.back)
        click(t.back)
        shown(t.changesTitle)
        pressBack()
        shown(t.openTrends)
        compose.onAllNodes(hasText(t.back) and hasClickAction()).assertCountEquals(0)
    }

    @Test @Config(qualifiers = "es-rES-w411dp-h891dp-night") fun `spanish report is reachable in dark theme with large text`() {
        RuntimeEnvironment.setFontScale(2f)
        show(demoReadings, demoMode = true)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(Spanish.openReport) and hasClickAction())
        click(Spanish.openReport)
        shown(Spanish.demoStrip)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Peso de referencia"))
        shown("Peso de referencia")
    }
}
