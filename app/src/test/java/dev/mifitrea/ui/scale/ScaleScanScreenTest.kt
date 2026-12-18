package dev.mifitrea.ui.scale

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.data.scale.SaveReading
import dev.mifitrea.data.scale.ScaleScan
import dev.mifitrea.data.scaleprotocol.strict.StrictSyntheticBeacons as B
import dev.mifitrea.data.scaleprotocol.strict.hex
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScaleScanScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val host = object : ExternalResource() {
        override fun before() {
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)
    private var calls = 0
    private val saved = mutableListOf<ScaleReading>()
    private var exited = false

    private fun show(grant: Boolean = true) {
        val permissions = arrayOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT")
        if (grant) shadowOf(app).grantPermissions(*permissions) else shadowOf(app).denyPermissions(*permissions)
        val scan = ScaleScan({
            calls++
            flowOf(hex(B.MEASUREMENT), hex(B.HIGH_FREQUENCY))
        }, Clock.fixed(Instant.ofEpochSecond(1700000010), ZoneOffset.UTC))
        compose.setContent {
            MiFitReaTheme { ScaleScanScreen({ exited = true }, { saved.add(it); SaveReading.NEW }, scan) }
        }
        compose.waitForIdle()
        assertEquals(0, calls)
    }

    private fun listen(withKey: Boolean) {
        compose.onNodeWithTag("scale_listen").assertIsNotEnabled()
        compose.onNodeWithTag("scale_address").performTextInput(B.MAC)
        if (withKey) compose.onNodeWithTag("scale_key").performTextInput("0f1e2d3c4b5a69788796a5b4c3d2e1f0")
        compose.onNodeWithTag("scale_listen").performClick()
        compose.waitForIdle()
        assertEquals(1, calls)
        assertTrue(saved.isEmpty())
    }

    @Test fun noPromptOnEntry() {
        show(false)
        compose.onNodeWithText("Permitir dispositivos cercanos").assertIsDisplayed()
        compose.onNodeWithTag("scale_address").assertDoesNotExist()
    }

    @Test fun signalOnlyWithoutKey() {
        show()
        listen(false)
        compose.onNodeWithText("Señal MiBeacon", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("scale_confirm").assertDoesNotExist()
    }

    @Test fun cancelPreview() {
        show()
        listen(true)
        compose.onNodeWithTag("scale_confirm").assertIsEnabled()
        compose.onNodeWithText("Cancelar y volver").performClick()
        compose.waitForIdle()
        assertTrue(exited)
        assertTrue(saved.isEmpty())
    }

    @Test fun confirmOnce() {
        show()
        listen(true)
        compose.onNodeWithTag("scale_confirm").performClick()
        compose.onNodeWithText("Pesada guardada en este teléfono.").assertIsDisplayed()
        compose.onNodeWithTag("scale_confirm").assertDoesNotExist()
        assertEquals(1, saved.size)
        assertEquals(72.5, saved.single().weightKg(), 0.001)
    }
}
