package dev.mifitrea.ui.scale

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val EN = "en-rGB-w411dp-h6000dp"
private const val ES = "es-rES-w411dp-h6000dp"

/** H02, H16 and H20 states that need the scale itself: pending, never simulated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParityScaleExtrasTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    private fun show(demo: Boolean) {
        val readings = ScaleDemo.readings(LocalDate.of(2026, 12, 16), ZoneId.of("Europe/Madrid"))
        compose.setContent { MiFitReaTheme { ScaleScreen(readings, demo, {}, { _, _ -> }) } }
    }

    @Test @Config(qualifiers = ES) fun `spanish pending data and gateway are explicit with a demo reading list`() {
        show(demo = true)
        compose.onNodeWithTag("parity_scale_pending").assertIsDisplayed()
        compose.onNode(hasText("Pendiente: no se ha recogido nada de la báscula y no se supone ninguna cantidad.")).assertIsDisplayed()
        compose.onNode(hasText("Recoger datos de la báscula")).assertIsNotEnabled()
        compose.onNode(hasText("Sin soporte en esta app")).assertIsDisplayed()
    }

    @Test @Config(qualifiers = EN) fun `english pending data and gateway are explicit with no readings at all`() {
        compose.setContent { MiFitReaTheme { ScaleScreen(emptyList(), false, {}, { _, _ -> }) } }
        compose.onNodeWithTag("parity_scale_pending").assertIsDisplayed()
        compose.onNode(hasText("Pending: nothing has been collected from the scale, and no count is assumed.")).assertIsDisplayed()
        compose.onNode(hasText("Collect data from the scale")).assertIsNotEnabled()
        compose.onNode(hasText("Not supported by this app")).assertIsDisplayed()
    }
}
