package dev.mifitrea.ui.band

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.data.band.BandLinkState
import dev.mifitrea.data.band.BandReadState
import dev.mifitrea.data.band.BandStandardResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BandStatusTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    @Test
    fun pairingAloneNeverOffersDeviceReads() {
        val state = mutableStateOf(BandLinkState.BONDED)
        compose.setContent { BandStatus(state.value, false) {} }
        val read = hasText("Leer batería y servicios")
        compose.onNode(read).assertDoesNotExist()
        compose.runOnIdle { state.value = BandLinkState.CONNECTED }
        compose.onNode(read).assertIsDisplayed()
        compose.runOnIdle { state.value = BandLinkState.DISCONNECTED }
        compose.onNode(read).assertDoesNotExist()
    }

    @Test
    fun onlyOneRequestAndZeroIsAValidBatteryLevel() {
        val reply = CompletableDeferred<BandStandardResult>()
        var calls = 0
        compose.setContent {
            Column { DirectRead { calls++; reply.await() } }
        }
        assertEquals(0, calls)
        compose.onNode(hasText("Leer batería y servicios")).performClick()
        compose.onNode(hasText("Leyendo la pulsera…")).assertIsNotEnabled()
        assertEquals(1, calls)
        compose.runOnIdle { reply.complete(BandStandardResult(BandReadState.SUCCESS, 0, true, false)) }
        compose.onNode(hasText("Batería de la pulsera · 0%", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("Servicio de pulso · detectado", substring = true)).assertIsDisplayed()
    }

    @Test
    fun removingThePanelCancelsThePendingRead() {
        val open = mutableStateOf(true)
        var closed = false
        compose.setContent {
            if (open.value) {
                Column {
                    DirectRead {
                        try {
                            awaitCancellation()
                        } finally {
                            closed = true
                        }
                    }
                }
            }
        }
        compose.onNode(hasText("Leer batería y servicios")).performClick()
        compose.onNode(hasText("Leyendo la pulsera…")).assertIsNotEnabled()
        compose.runOnIdle { open.value = false }
        compose.runOnIdle { assertEquals(true, closed) }
    }

    @Test
    fun noLeLinkNeverDisplaysData() {
        compose.setContent { Column { DirectRead { BandStandardResult(BandReadState.NO_LE_LINK) } } }
        compose.onNode(hasText("Leer batería y servicios")).performClick()
        compose.onNode(hasText("bajo consumo", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("Batería de la pulsera", substring = true)).assertDoesNotExist()
    }
}
