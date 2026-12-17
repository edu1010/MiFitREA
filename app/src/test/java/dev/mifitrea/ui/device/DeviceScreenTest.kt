package dev.mifitrea.ui.device

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.ui.theme.MiFitReaTheme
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

private const val ES = "es-rES-w411dp-h3000dp"

/** Invented preferences only. Spanish text is asserted; the English file has the same keys by the catalog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = ES)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceScreenTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    private val prefs = FakeDevicePreferences()
    private var workouts = 0
    private var sync = 0
    private var faces = 0

    private fun show(store: DevicePreferences = prefs) {
        compose.setContent {
            MiFitReaTheme {
                DeviceScreen(
                    onWorkouts = { workouts++ },
                    onSync = { sync++ },
                    onFaces = { faces++ },
                    prefs = store,
                    band = { Text("PANEL DE PRUEBA") },
                )
            }
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun overviewShowsTheStatusPanelAndOnlyForwardsTheRealShortcuts() {
        show()
        compose.onNode(hasText("PANEL DE PRUEBA")).assertIsDisplayed()
        tap("device_sync")
        tap("device_faces")
        tap("device_faces")
        tap("device_workouts")
        assertEquals(listOf(1, 2, 1), listOf(sync, faces, workouts))
        // Opening a menu does not trigger any of them.
        tap("device_section_system")
        assertEquals(listOf(1, 2, 1), listOf(sync, faces, workouts))
    }

    @Test
    fun everyMenuOpensWithItsPendingNoteAndBackReturns() {
        show()
        listOf("notifications", "sensors", "alarms", "health", "apps", "system").forEach { id ->
            tap("device_section_$id")
            compose.onNode(hasText("Pendiente: estas opciones", substring = true)).assertIsDisplayed()
            compose.onNodeWithTag("device_sync").assertDoesNotExist()
            tap("device_back")
            compose.onNodeWithTag("device_section_$id").assertExists()
        }
    }

    @Test
    fun systemBackClosesTheOpenSectionFirst() {
        show()
        tap("device_section_apps")
        compose.onNodeWithTag("device_setting_app_music").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag("device_sync").assertExists()
    }

    @Test
    fun aSwitchIsStoredWhenToggled() {
        show()
        tap("device_section_notifications")
        compose.onNodeWithTag("device_setting_notify_calls").assertIsOff()
        tap("device_setting_notify_calls")
        compose.onNodeWithTag("device_setting_notify_calls").assertIsOn()
        assertEquals(1, prefs.getInt("notify_calls", 0))
    }

    @Test
    fun storedValuesAreShownOnAFreshScreen() {
        prefs.putInt("notify_apps", 1)
        prefs.putInt("alarm_1_time", 6 * 60 + 5)
        show()
        tap("device_section_notifications")
        compose.onNodeWithTag("device_setting_notify_apps").assertIsOn()
        tap("device_back")
        tap("device_section_alarms")
        compose.onNode(hasText("Alarma 1, hora: 06:05")).assertIsDisplayed()
    }

    @Test
    fun alarmTimeButtonsHaveDescriptionsAndStoreTheNewTime() {
        show()
        tap("device_section_alarms")
        compose.onNode(hasText("Alarma 1, hora: 07:00")).assertIsDisplayed()
        compose.onNode(hasContentDescription("Alarma 1: una hora después")).performScrollTo().performClick()
        compose.onNode(hasText("Alarma 1, hora: 08:00")).assertIsDisplayed()
        compose.onNode(hasContentDescription("Alarma 1: cinco minutos antes")).performScrollTo().performClick()
        compose.onNode(hasText("Alarma 1, hora: 08:55")).assertIsDisplayed()
        assertEquals(8 * 60 + 55, prefs.getInt("alarm_1_time", 0))
        compose.onNode(hasText("Alarma 2, hora: 07:30")).assertIsDisplayed()
    }

    @Test
    fun vibrationStrengthIsAChoiceWithMediumByDefault() {
        show()
        tap("device_section_system")
        compose.onNode(hasText("Media")).assertIsDisplayed()
        compose.onNode(hasText("Alta")).performScrollTo().performClick()
        assertEquals(2, prefs.getInt("system_vibration_level", -1))
    }

    @Test
    fun aRejectedWriteLeavesTheSwitchAndTellsTheUser() {
        show()
        tap("device_section_sensors")
        prefs.failWrites = true
        tap("device_setting_sensor_spo2")
        compose.onNodeWithTag("device_setting_sensor_spo2").assertIsOff()
        compose.onNode(hasText("No se pudo guardar el cambio", substring = true)).assertIsDisplayed()
        assertEquals(0, prefs.getInt("sensor_spo2", 0))
    }

    @Test
    fun aboutShowsMissingFactsAsMissingNeverAsZero() {
        show()
        tap("device_section_about")
        // Firmware y batería se muestran sin leer, nunca como 0 %.
        compose.onAllNodes(hasText("Sin leer")).assertCountEquals(2)
        // Última carga y última sincronización no están disponibles.
        compose.onAllNodes(hasText("No disponible")).assertCountEquals(2)
        compose.onNode(hasText("0%", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Pendiente: estas opciones", substring = true)).assertDoesNotExist()
    }
}
