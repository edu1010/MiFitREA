package dev.mifitrea.ui.workouts

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

private const val ES = "es-rES-w411dp-h3000dp"

/** Memory-only ratings; [failWrites] simulates storage that rejects a change. */
private class FakeEffortStore(private val values: MutableMap<SessionKey, Int> = mutableMapOf()) : EffortStore {
    var failWrites = false
    override fun get(key: SessionKey): Int? = values[key]
    override fun put(key: SessionKey, value: Int?): Boolean {
        if (failWrites) return false
        if (value == null) values.remove(key) else values[key] = value
        return true
    }
}

/** Invented sessions, an invented rating store and no band: only what the detail draws and stores. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = ES)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdvancedWorkoutSectionTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    private val base = Instant.parse("2026-01-01T12:00:00Z")
    private fun at(seconds: Long): Instant = base.plusSeconds(seconds)

    private fun series(type: SampleType, period: Long?, vararg points: Pair<Long, Double>) = SampleSeries(
        type, period?.let(Duration::ofSeconds), points.map { (second, value) -> Sample(at(second), value) },
    )

    private fun session(
        samples: List<SampleSeries> = emptyList(),
        pauses: Pauses = Pauses.Documented(emptyList()),
        sport: Sport = Sport.OUTDOOR_RUN,
        id: String = "w1",
    ) = WorkoutSession(
        key = SessionKey("test-source", id),
        source = Source("test-source", Provenance.DIRECT),
        sport = sport,
        interval = TimeInterval(base, at(600)),
        zone = ZoneOffset.UTC,
        pauses = pauses,
        samples = samples,
    )

    private fun show(session: WorkoutSession, store: EffortStore = FakeEffortStore(), fontScale: Float = 1f) {
        compose.setContent {
            MiFitReaTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { AdvancedWorkoutSection(session, store) }
                }
            }
        }
    }

    private fun text(value: String, substring: Boolean = false) = hasText(value, substring = substring)
    private fun shown(value: String, substring: Boolean = false) =
        compose.onNode(text(value, substring)).performScrollTo().assertIsDisplayed()
    private fun absent(value: String, substring: Boolean = false) =
        compose.onAllNodes(text(value, substring)).assertCountEquals(0)
    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    private val cadence = series(SampleType.CADENCE, 10, 0L to 150.0, 10L to 160.0, 20L to 155.0, 120L to 148.0, 130L to 149.0)
    private val runSpeed = series(SampleType.SPEED, 10, 0L to 3.0, 10L to 3.2, 20L to 0.0, 30L to 3.1)
    private val altitude = series(SampleType.ALTITUDE, 10, 0L to 640.0, 10L to 655.5, 20L to 648.0)

    // ---- esfuerzo percibido ----

    @Test
    fun aRatingIsStoredShownAndCanBeCleared() {
        val s = session()
        val store = FakeEffortStore()
        show(s, store)
        shown("Aún sin valoración.")
        compose.onNodeWithTag("effort_clear").performScrollTo().assertIsNotEnabled()

        tap("effort_7")
        shown("Tu valoración: 7 de 10, Muy duro")
        compose.onNodeWithTag("effort_7").assertIsSelected()
        assertEquals(7, store.get(s.key))
        compose.onNodeWithTag("effort_clear").performScrollTo().assertIsEnabled()

        tap("effort_clear")
        shown("Aún sin valoración.")
        assertNull(store.get(s.key))
    }

    @Test
    fun zeroIsARatingNotAnAbsentOne() {
        val s = session()
        val store = FakeEffortStore()
        show(s, store)
        tap("effort_0")
        shown("Tu valoración: 0 de 10, Nada en absoluto")
        assertEquals(0, store.get(s.key))
        compose.onNodeWithTag("effort_clear").performScrollTo().assertIsEnabled()
    }

    @Test
    fun eachWorkoutKeepsItsOwnRating() {
        val a = session(id = "a")
        val b = session(id = "b")
        val store = FakeEffortStore(mutableMapOf(a.key to 4))
        show(b, store)
        shown("Aún sin valoración.")
        absent("Tu valoración", substring = true)
    }

    @Test
    fun aStoredRatingIsShownOnANewScreen() {
        val a = session(id = "a")
        show(a, FakeEffortStore(mutableMapOf(a.key to 4)))
        shown("Tu valoración: 4 de 10, Algo duro")
        compose.onNodeWithTag("effort_4").assertIsSelected()
    }

    @Test
    fun aRejectedWriteKeepsTheOldRatingAndSaysSo() {
        val s = session()
        val store = FakeEffortStore(mutableMapOf(s.key to 3))
        show(s, store)
        store.failWrites = true
        tap("effort_9")
        compose.onNodeWithTag("effort_message").performScrollTo().assertIsDisplayed()
        shown("No se pudo guardar la valoración", substring = true)
        shown("Tu valoración: 3 de 10, Moderado")
        assertEquals(3, store.get(s.key))

        store.failWrites = false
        tap("effort_9")
        compose.onNodeWithTag("effort_message").assertDoesNotExist()
        assertEquals(9, store.get(s.key))
    }

    @Test
    fun theRatingStaysOnThePhoneAndIsDescribedAsSuch() {
        show(session())
        shown("Se guarda solo en este teléfono. No se envía a ningún sitio.")
    }

    @Test
    fun everyOptionIsDescribedForScreenReaders() {
        show(session())
        compose.onNode(hasContentDescription("5 de 10, Duro")).assertExists()
        compose.onNode(hasContentDescription("10 de 10, Máximo")).assertExists()
        compose.onNode(hasContentDescription("0 de 10, Nada en absoluto")).assertExists()
    }

    @Test
    fun largeTextKeepsEveryTouchTargetBigEnough() {
        show(session(listOf(cadence)), fontScale = 2f)
        listOf("effort_0", "effort_5", "effort_10", "effort_clear").forEach {
            compose.onNodeWithTag(it).performScrollTo().assertHeightIsAtLeast(48.dp)
        }
        compose.onNodeWithTag("effort_10").assertWidthIsAtLeast(48.dp)
        assertTrue(compose.onAllNodes(hasText("Ver datos como texto")).fetchSemanticsNodes().isNotEmpty())
    }

    // ---- métricas ausentes ----

    @Test
    fun strideLoadAndRecoveryAreSaidToBeMissingNeverZero() {
        show(session())
        listOf("missing_stride" to "Longitud de zancada", "missing_load" to "Carga de entrenamiento", "missing_recovery" to "Tiempo de recuperación")
            .forEach { (tag, label) ->
                compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assert(hasText(label) and hasText("No disponible"))
            }
        shown("Este origen no proporciona estas cifras", substring = true)
    }

    // ---- gráficas ----

    @Test
    fun withoutSeriesEveryChartSaysSoAndAltitudeIsLeftOut() {
        show(session())
        shown("Este entrenamiento no tiene muestras de cadencia.")
        shown("Este entrenamiento no tiene muestras de velocidad. No se deducen de la ruta ni de la distancia.")
        absent("Altitud")
        shown("No se registró ninguna pausa ni ningún hueco de muestras.")
    }

    @Test
    fun cadenceHasATextAlternativeWithItsGapAsASegment() {
        show(session(listOf(cadence)))
        shown("Cadencia de", substring = true)
        shown("2 tramos", substring = true)
        absent("Tramo 1:", substring = true)
        // The first text version is the cadence chart.
        compose.onAllNodes(hasText("Ver datos como texto")).onFirst().performScrollTo().performClick()
        shown("Tramo 1:", substring = true)
        shown("Tramo 2:", substring = true)
        shown("Ocultar texto de datos")
        assertTrue(compose.onAllNodes(hasText("spm", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun runningReadsAsPaceAndStandingStillIsLeftOut() {
        show(session(listOf(runSpeed), sport = Sport.OUTDOOR_RUN))
        shown("Ritmo")
        absent("Velocidad")
        // 3.0 and 3.2 m/s are 5:33 and 5:12 per km; the 0 m/s sample has no pace and breaks the line.
        shown("Ritmo de", substring = true)
        shown("5:13 min/km", substring = true)
        shown("5:33 min/km", substring = true)
        shown("2 tramos", substring = true)
        shown("los momentos por debajo de 0,5 m/s", substring = true)
    }

    @Test
    fun cyclingReadsAsSpeedInKilometersPerHour() {
        val ride = series(SampleType.SPEED, 10, 0L to 8.0, 10L to 9.0)
        show(session(listOf(ride), sport = Sport.OUTDOOR_CYCLING))
        shown("Velocidad")
        absent("Ritmo")
        shown("28,8 km/h", substring = true)
        shown("32,4 km/h", substring = true)
    }

    @Test
    fun altitudeAppearsOnlyWithASeries() {
        show(session(listOf(altitude)))
        shown("Altitud")
        shown("640 m", substring = true)
        shown("656 m", substring = true)
        shown("El origen no indica cómo se midió la altitud.", substring = true)
    }

    @Test
    fun anEmptyAltitudeSeriesCountsAsNone() {
        show(session(listOf(series(SampleType.ALTITUDE, 10))))
        absent("Altitud")
    }

    @Test
    fun aSeriesWithoutASamplingPeriodIsNotJoined() {
        show(session(listOf(series(SampleType.CADENCE, null, 0L to 150.0, 10L to 151.0, 20L to 152.0))))
        shown("sin unir entre sí", substring = true)
        shown("Se desconoce el intervalo de muestreo", substring = true)
    }

    // ---- interrupciones ----

    @Test
    fun pausesAndGapsAreCountedApart() {
        val points = (0L..90L step 10).map { it to 120.0 }.toTypedArray()
        val hr = series(SampleType.HEART_RATE, 10, *points, 300L to 118.0)
        show(session(listOf(hr), Pauses.Documented(listOf(TimeInterval(at(100), at(160))))))
        shown("1 pausa, 1 min en total.")
        shown("1 tramo sin muestras que ninguna pausa explica.")
    }

    @Test
    fun unknownPausesAreNotPresentedAsNone() {
        show(session(pauses = Pauses.Unknown))
        shown("No se registraron las pausas", substring = true)
        absent("No se registró ninguna pausa", substring = true)
    }

    @Test
    fun documentedPausesAppearInTheTextVersion() {
        show(session(pauses = Pauses.Documented(listOf(TimeInterval(at(100), at(160))))))
        shown("1 pausa, 1 min en total.")
        compose.onAllNodes(hasText("Ver datos como texto")).onFirst().performScrollTo().performClick()
        shown("(1 min)", substring = true)
    }

    // ---- el detalle completo ----

    @Test
    fun theDetailKeepsItsContractAndShowsTheNewCards() {
        // The demo walk has a route and heart rate: two charts with the existing text button.
        val demo = DemoSessions.t02
        compose.setContent {
            MiFitReaTheme { WorkoutDetail(demo, emptyList(), Modifier) }
        }
        shown("Esfuerzo percibido")
        shown("Otras métricas avanzadas")
        shown("Interrupciones")
        // The existing cards and their text button are still there and still unambiguous.
        shown("Frecuencia cardiaca")
        compose.onAllNodes(hasText("Ver como texto") and hasClickAction()).assertCountEquals(2)
        assertFalse(compose.onAllNodes(hasText("DEMO", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aRatingMadeInTheDetailReachesPrivateStorage() {
        val demo = DemoSessions.t01
        compose.setContent { MiFitReaTheme { WorkoutDetail(demo, emptyList(), Modifier) } }
        tap("effort_6")
        shown("Tu valoración: 6 de 10, Bastante duro")
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(6, SharedEffortStore(context).get(demo.key))
        // The stored file names nothing about the workout.
        val prefs = context.getSharedPreferences("workout_effort", Context.MODE_PRIVATE)
        assertTrue(prefs.all.keys.all { it.startsWith("effort.") })
        assertFalse(prefs.all.keys.any { demo.key.externalId in it || demo.key.sourceId in it })
    }

    @Test
    fun theSharedStoreSurvivesANewInstanceAndClears() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val key = SessionKey("test-source", "persist")
        assertNull(SharedEffortStore(context).get(key))
        assertTrue(SharedEffortStore(context).put(key, 0))
        assertEquals(0, SharedEffortStore(context).get(key))
        assertTrue(SharedEffortStore(context).put(key, null))
        assertNull(SharedEffortStore(context).get(key))
        // Anything that is not a rating is not stored.
        assertTrue(SharedEffortStore(context).put(key, 42))
        assertNull(SharedEffortStore(context).get(key))
    }
}
