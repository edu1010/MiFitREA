package dev.mifitrea.ui.imports

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.R
import dev.mifitrea.data.healthconnect.HcMetric
import dev.mifitrea.data.healthconnect.ImportNote
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.ImportedWorkout
import dev.mifitrea.data.healthconnect.MI_FITNESS_PACKAGE
import dev.mifitrea.data.healthconnect.NoteKind
import dev.mifitrea.data.healthconnect.Rejection
import dev.mifitrea.data.healthconnect.SourceVersion
import dev.mifitrea.data.healthconnect.WorkoutNormalizer
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.Instant
import java.time.ZoneOffset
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

/** Invented batches only: no platform, permissions or storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportPreviewScreenTest {

    // The app does not ship the Compose test manifest, so the empty host activity is registered here.
    private val registerHost = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }

    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(registerHost).around(compose)

    private val confirmed = mutableListOf<Set<SessionKey>>()
    private var cancelled = 0

    private val run = workout("synthetic-run", Sport.OUTDOOR_RUN, distanceM = 2500.0)
    private val ride = workout(
        "synthetic-ride",
        Sport.INDOOR_CYCLING,
        day = 11,
        notes = setOf(
            ImportNote(NoteKind.ZONE_ASSUMED),
            ImportNote(NoteKind.METRIC_NOT_GRANTED, HcMetric.STEPS),
        ),
    )
    private val routed = workout("synthetic-routed", Sport.OUTDOOR_WALK, day = 12, withRoute = true)
    private val foreign = workout("synthetic-foreign", Sport.OTHER, day = 13, origin = "com.example.other")

    private fun batch(vararg workouts: ImportedWorkout) = ImportResult.Completed(
        workouts = workouts.toList(),
        rejected = listOf(Rejection("secret-id", "secret reason")),
        skippedOtherOrigins = 2,
        checkpoint = Instant.parse("2026-12-01T00:00:00Z"),
    )

    private fun show(batch: ImportResult.Completed, busy: Boolean = false, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                MiFitReaTheme {
                    ImportPreviewScreen(batch, { confirmed += it }, { cancelled++ }, busy = busy)
                }
            }
        }
    }

    private fun text(id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    private fun assertShown(value: String) {
        compose.onNode(hasText(value), useUnmergedTree = true).assertExists()
    }

    private fun card(sport: Int) = compose.onNode(isToggleable() and hasText(text(sport)))

    private fun button(label: String) = compose.onNode(hasClickAction() and hasText(label))

    @Test
    @Config(qualifiers = EN)
    fun `english confirms only the selected workout`() = selectionFlow()

    @Test
    @Config(qualifiers = ES)
    fun `spanish confirms only the selected workout`() = selectionFlow()

    private fun selectionFlow() {
        show(batch(run, ride))
        card(R.string.workout_sport_outdoor_run).assertIsOff()
        card(R.string.workout_sport_indoor_cycling).assertIsOff()
        assertShown(text(R.string.import_selection_count, 0, 2))
        button(text(R.string.import_confirm, 0)).assertIsNotEnabled()

        card(R.string.workout_sport_outdoor_run).performClick()
        card(R.string.workout_sport_outdoor_run).assertIsOn()
        assertShown(text(R.string.import_selection_count, 1, 2))
        button(text(R.string.import_confirm, 1)).assertIsEnabled().performClick()
        compose.waitForIdle()

        assertEquals(listOf(setOf(run.key)), confirmed)
        assertEquals(0, cancelled)

        card(R.string.workout_sport_outdoor_run).performClick()
        button(text(R.string.import_confirm, 0)).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = EN)
    fun `workouts with a route cannot be selected but the rest can`() {
        show(batch(run, routed))
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        assertShown(text(R.string.import_blocked_route))
        assertShown(text(R.string.import_selection_count, 0, 1))
    }

    @Test
    @Config(qualifiers = ES)
    fun `summary shows counts and warnings without internal text`() {
        show(batch(run, ride))
        assertShown(compose.activity.resources.getQuantityString(R.plurals.import_skipped, 2, 2))
        assertShown(compose.activity.resources.getQuantityString(R.plurals.import_rejected, 1, 1))
        assertShown(text(R.string.import_zone_assumed, "UTC+01:00"))
        assertShown(text(R.string.import_note_not_granted, text(R.string.import_metric_steps)))
        assertShown(text(R.string.import_distance, "2,50 km"))
        assertShown(text(R.string.import_distance, text(R.string.workout_not_available)))
        for (hidden in listOf("secret", "synthetic-", "com.xiaomi", "hc:", "Band 10")) {
            compose.onAllNodes(hasText(hidden, substring = true, ignoreCase = true), useUnmergedTree = true)
                .assertCountEquals(0)
        }
    }

    @Test
    @Config(qualifiers = EN)
    fun `cancel reports once and confirms nothing`() {
        show(batch(run))
        card(R.string.workout_sport_outdoor_run).performClick()
        button(text(R.string.import_cancel)).performClick()
        compose.waitForIdle()

        assertEquals(1, cancelled)
        assertEquals(emptyList<Set<SessionKey>>(), confirmed)
    }

    @Test
    @Config(qualifiers = EN)
    fun `busy disables selection and both actions`() {
        show(batch(run), busy = true)
        card(R.string.workout_sport_outdoor_run).assertIsNotEnabled()
        button(text(R.string.import_confirm, 0)).assertIsNotEnabled()
        button(text(R.string.import_cancel)).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = EN)
    fun `a new batch starts without selection even with the same keys`() {
        val first = batch(run)
        val second = batch(run)
        assertEquals(first, second)
        var current by mutableStateOf(first, referentialEqualityPolicy())
        compose.setContent {
            MiFitReaTheme { ImportPreviewScreen(current, { confirmed += it }, { cancelled++ }) }
        }
        card(R.string.workout_sport_outdoor_run).performClick()
        card(R.string.workout_sport_outdoor_run).assertIsOn()

        current = second
        compose.waitForIdle()

        card(R.string.workout_sport_outdoor_run).assertIsOff()
        button(text(R.string.import_confirm, 0)).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = EN)
    fun `recreation empties the selection of the same batch`() {
        val restoration = StateRestorationTester(compose)
        val same = batch(run)
        restoration.setContent {
            MiFitReaTheme { ImportPreviewScreen(same, { confirmed += it }, { cancelled++ }) }
        }
        card(R.string.workout_sport_outdoor_run).performClick()
        card(R.string.workout_sport_outdoor_run).assertIsOn()

        restoration.emulateSavedInstanceStateRestore()

        card(R.string.workout_sport_outdoor_run).assertIsOff()
        button(text(R.string.import_confirm, 0)).assertIsNotEnabled()
        assertEquals(emptyList<Set<SessionKey>>(), confirmed)
    }

    @Test
    @Config(qualifiers = EN)
    fun `english refuses a mixed batch whole`() = refusalFlow(batch(run, foreign), R.string.import_refused_mixed)

    @Test
    @Config(qualifiers = ES)
    fun `spanish refuses a mixed batch whole`() = refusalFlow(batch(run, foreign), R.string.import_refused_mixed)

    @Test
    @Config(qualifiers = EN)
    fun `english refuses a batch from another app`() = refusalFlow(batch(foreign), R.string.import_refused_origin)

    @Test
    @Config(qualifiers = ES)
    fun `spanish refuses a batch from another app`() = refusalFlow(batch(foreign), R.string.import_refused_origin)

    private fun refusalFlow(refused: ImportResult.Completed, reason: Int) {
        show(refused)
        assertShown(text(reason))
        assertShown(text(R.string.import_refused_nothing_saved))
        // Only cancel can be pressed, and no workout detail is composed.
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        for (detail in listOf(R.string.workout_sport_outdoor_run, R.string.workout_sport_other)) {
            compose.onAllNodes(hasText(text(detail)), useUnmergedTree = true).assertCountEquals(0)
        }
        compose.onAllNodes(hasText("2026", substring = true), useUnmergedTree = true).assertCountEquals(0)

        button(text(R.string.import_cancel)).performClick()
        compose.waitForIdle()
        assertEquals(1, cancelled)
        assertEquals(emptyList<Set<SessionKey>>(), confirmed)
    }

    @Test
    @Config(qualifiers = "es-rES-w320dp-h640dp")
    fun `large text on a small screen still reaches both actions`() {
        show(batch(run, ride), fontScale = 2f)
        for (label in listOf(text(R.string.import_confirm, 0), text(R.string.import_cancel))) {
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(label))
            compose.onNode(hasText(label)).assertIsDisplayed()
        }
    }

    private fun workout(
        id: String,
        sport: Sport,
        day: Int = 10,
        distanceM: Double? = null,
        origin: String = MI_FITNESS_PACKAGE,
        withRoute: Boolean = false,
        notes: Set<ImportNote> = emptySet(),
    ): ImportedWorkout {
        val source = WorkoutNormalizer.sourceFor(origin)
        val start = Instant.parse("2026-11-${day}T08:00:00Z")
        return ImportedWorkout(
            session = WorkoutSession(
                key = SessionKey(source.id, id),
                source = source,
                sport = sport,
                interval = TimeInterval(start, start.plusSeconds(1200)),
                zone = ZoneOffset.ofHours(1),
                totals = Totals(distanceM = distanceM),
                route = if (withRoute) Route(RouteOrigin.IMPORTED, listOf(RoutePoint(start, 0.0, 0.0))) else null,
            ),
            version = SourceVersion(start, 0),
            origin = origin,
            rawExerciseType = 0,
            reportedDevice = null,
            notes = notes,
        )
    }
}
