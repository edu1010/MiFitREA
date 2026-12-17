package dev.mifitrea.ui.device

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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

private const val EN = "en-rGB-w411dp-h3000dp"
private const val ES = "es-rES-w411dp-h3000dp"

/** F36 to F41 extras: actions that depend on the band are shown, disabled, with a pending reason. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParityDeviceMoreTest {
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
    private var sync = 0

    private fun show() {
        compose.setContent {
            MiFitReaTheme {
                DeviceScreen(onWorkouts = {}, onSync = { sync++ }, onFaces = {}, prefs = prefs, band = {})
            }
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test @Config(qualifiers = ES) fun `spanish more page shows versions security and a disabled unlink`() {
        show()
        tap("device_section_about")
        compose.onNodeWithTag("parity_more_app_version").assertIsDisplayed()
        compose.onNode(hasText("Aún no leída de la pulsera")).assertIsDisplayed()
        compose.onNodeWithTag("parity_security_lock").assertIsDisplayed()
        compose.onNode(hasText("Desvincular la pulsera")).performScrollTo().assertIsNotEnabled()
        compose.onNode(hasText("Pendiente: desvincular cambiaría", substring = true)).assertIsDisplayed()
        // Pressing the disabled button changes nothing: still on the same page, nothing was sent.
        compose.onNode(hasText("Desvincular la pulsera")).performClick()
        compose.onNodeWithTag("parity_unlink").assertIsDisplayed()
        assertEquals(0, sync)
    }

    @Test @Config(qualifiers = EN) fun `english more page shows versions security and a disabled unlink`() {
        show()
        tap("device_section_about")
        compose.onNode(hasText("Not read from the band yet")).assertIsDisplayed()
        compose.onNode(hasText("Unlink band")).performScrollTo().assertIsNotEnabled()
        compose.onNode(hasText("Pending: unlinking would change the pairing", substring = true)).assertIsDisplayed()
    }

    @Test @Config(qualifiers = ES) fun `spanish apps notifications and system list their pending actions`() {
        show()
        tap("device_section_apps")
        listOf("Enviar las alarmas a la pulsera", "Ordenar las aplicaciones de la pulsera", "Controlar la música desde la pulsera").forEach {
            compose.onNode(hasText(it)).performScrollTo().assertIsNotEnabled()
        }
        tap("device_back")
        tap("device_section_notifications")
        compose.onNode(hasText("Elegir las aplicaciones con permiso de aviso")).performScrollTo().assertIsNotEnabled()
        tap("device_back")
        tap("device_section_system")
        compose.onNode(hasText("Buscar mi pulsera")).performScrollTo().assertIsNotEnabled()
        compose.onNode(hasText("Pendiente: haría vibrar la pulsera", substring = true)).assertIsDisplayed()
    }

    @Test @Config(qualifiers = EN) fun `english apps and system list their pending actions and keep the stored settings`() {
        show()
        tap("device_section_apps")
        compose.onNode(hasText("Reorder the band apps")).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("device_setting_app_music").assertExists()
        tap("device_back")
        tap("device_section_system")
        compose.onNode(hasText("Find my band")).performScrollTo().assertIsNotEnabled()
    }
}
