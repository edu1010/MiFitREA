package dev.mifitrea.data.band

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Entorno sintético: identificadores opacos en lugar de dispositivos y ninguna dirección. */
@OptIn(ExperimentalCoroutinesApi::class)
class BandLinkMonitorTest {

    private class FakeEnv : BandLinkEnvironment {
        var supported = true
        var permitted = true
        var enabled = true
        var bonded = listOf<BondedDevice>()
        var current: Boolean? = null
        var gatt: Boolean? = null
        var failBonded: RuntimeException? = null
        var failListen = false
        var listener: ((LinkEvent) -> Unit)? = null
        var registrations = 0
        var closes = 0

        override fun isSupported() = supported
        override fun hasPermission() = permitted
        override fun isEnabled() = enabled
        override fun bondedDevices(): List<BondedDevice> {
            failBonded?.let { throw it }
            return bonded
        }
        override fun currentConnection(device: BondedDevice) = current
        override fun gattConnected(device: BondedDevice) = gatt
        override fun listen(onEvent: (LinkEvent) -> Unit): AutoCloseable {
            if (failListen) throw IllegalStateException("registro rechazado")
            registrations++
            listener = onEvent
            return AutoCloseable { closes++; listener = null }
        }

        fun emit(e: LinkEvent) = listener!!.invoke(e)
    }

    private val band = BondedDevice("band", "Xiaomi Smart Band 10")
    private val other = BondedDevice("other", "Auriculares sintéticos")

    private fun env(vararg devices: BondedDevice) = FakeEnv().apply { bonded = devices.toList() }

    private suspend fun firstState(e: FakeEnv) = BandLinkMonitor(e).observe().first()

    /** Recoge en segundo plano y devuelve la lista viva de estados. */
    private fun kotlinx.coroutines.test.TestScope.collectStates(e: FakeEnv): MutableList<BandLinkState> {
        val states = mutableListOf<BandLinkState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { BandLinkMonitor(e).observe().collect { states += it } }
        runCurrent()
        return states
    }

    // --- Estados iniciales ---

    @Test
    fun unsupported_registersNothing() = runTest {
        val e = env(band).apply { supported = false }
        assertEquals(BandLinkState.UNSUPPORTED, firstState(e))
        assertEquals(0, e.registrations)
    }

    @Test
    fun missingPermission() = runTest {
        assertEquals(BandLinkState.PERMISSION_REQUIRED, firstState(env(band).apply { permitted = false }))
    }

    @Test
    fun adapterOff() = runTest {
        assertEquals(BandLinkState.OFF, firstState(env(band).apply { enabled = false }))
    }

    @Test
    fun otherDevicesOnly_notFound() = runTest {
        val e = env(
            other,
            BondedDevice("b9", "Xiaomi Smart Band 9"),
            BondedDevice("pro", "Xiaomi Smart Band 10 Pro"),
            BondedDevice("noname", null),
        )
        assertEquals(BandLinkState.NOT_FOUND, firstState(e))
    }

    @Test
    fun twoMatches_ambiguous() = runTest {
        assertEquals(BandLinkState.AMBIGUOUS, firstState(env(band, BondedDevice("band2", "Xiaomi Smart Band 10 A1B2"))))
    }

    @Test
    fun bondWithoutEvidence_isBondedNotConnected() = runTest {
        assertEquals(BandLinkState.BONDED, firstState(env(band, other)))
    }

    @Test
    fun absentFromGatt_isNotDisconnected() = runTest {
        assertEquals(BandLinkState.BONDED, firstState(env(band).apply { gatt = null }))
        assertEquals(BandLinkState.CONNECTED, firstState(env(band).apply { gatt = true }))
    }

    @Test
    fun publicIsConnected_hasPriority() = runTest {
        assertEquals(BandLinkState.CONNECTED, firstState(env(band).apply { current = true }))
        assertEquals(BandLinkState.DISCONNECTED, firstState(env(band).apply { current = false; gatt = true }))
    }

    // --- Avisos mientras fluye ---

    @Test
    fun aclEvents_switchConnectedAndDisconnected() = runTest {
        val e = env(band, other)
        val states = collectStates(e)
        e.emit(LinkEvent.Acl("band", connected = true))
        runCurrent()
        e.emit(LinkEvent.Acl("band", connected = false))
        runCurrent()
        assertEquals(listOf(BandLinkState.BONDED, BandLinkState.CONNECTED, BandLinkState.DISCONNECTED), states)
    }

    @Test
    fun aclOfOtherDevice_isIgnored() = runTest {
        val e = env(band, other)
        val states = collectStates(e)
        e.emit(LinkEvent.Acl("other", connected = true))
        runCurrent()
        assertEquals(listOf(BandLinkState.BONDED), states)
    }

    @Test
    fun adapterOff_clearsObservedConnection() = runTest {
        val e = env(band)
        val states = collectStates(e)
        e.emit(LinkEvent.Acl("band", connected = true))
        runCurrent()
        e.enabled = false
        e.emit(LinkEvent.AdapterState(on = false))
        runCurrent()
        e.enabled = true
        e.emit(LinkEvent.AdapterState(on = true))
        runCurrent()
        assertEquals(
            listOf(BandLinkState.BONDED, BandLinkState.CONNECTED, BandLinkState.OFF, BandLinkState.BONDED),
            states,
        )
    }

    @Test
    fun bondRemoved_givesNotFound() = runTest {
        val e = env(band)
        val states = collectStates(e)
        e.bonded = emptyList()
        e.emit(LinkEvent.BondChanged)
        runCurrent()
        assertEquals(BandLinkState.NOT_FOUND, states.last())
    }

    @Test
    fun revocationDuringFlow_givesPermissionRequired() = runTest {
        val e = env(band)
        val states = collectStates(e)
        e.emit(LinkEvent.Acl("band", connected = true))
        runCurrent()
        e.failBonded = SecurityException("retirado")
        e.permitted = false
        e.emit(LinkEvent.NameChanged)
        runCurrent()
        assertEquals(BandLinkState.PERMISSION_REQUIRED, states.last())
        // Tras volver a conceder no se recupera el ACL anterior: sólo el vínculo.
        e.failBonded = null
        e.permitted = true
        e.emit(LinkEvent.NameChanged)
        runCurrent()
        assertEquals(BandLinkState.BONDED, states.last())
    }

    @Test
    fun securityExceptionWithPermission_isUnavailable() = runTest {
        assertEquals(BandLinkState.UNAVAILABLE, firstState(env(band).apply { failBonded = SecurityException("x") }))
        assertEquals(BandLinkState.UNAVAILABLE, firstState(env(band).apply { failBonded = IllegalStateException("x") }))
    }

    @Test
    fun repeatedStates_areNotEmittedTwice() = runTest {
        val e = env(band)
        val states = collectStates(e)
        e.emit(LinkEvent.NameChanged)
        e.emit(LinkEvent.BondChanged)
        runCurrent()
        assertEquals(listOf(BandLinkState.BONDED), states)
    }

    // --- Cierre ---

    @Test
    fun cancellation_unregistersReceiver() = runTest {
        val e = env(band)
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { BandLinkMonitor(e).observe().collect { } }
        runCurrent()
        assertEquals(1, e.registrations)
        job.cancel()
        runCurrent()
        assertEquals(1, e.closes)
        assertTrue(e.listener == null)
    }

    @Test
    fun firstOperator_alsoUnregisters() = runTest {
        val e = env(band)
        firstState(e)
        assertEquals(e.registrations, e.closes)
    }

    @Test
    fun listenFailure_isUnavailableWithoutLeak() = runTest {
        val e = env(band).apply { failListen = true }
        assertEquals(BandLinkState.UNAVAILABLE, firstState(e))
        assertEquals(0, e.registrations)
    }

    // --- Identificación ---

    @Test
    fun nameMatcher() {
        listOf("Xiaomi Smart Band 10", "xiaomi smart band 10", " Xiaomi Smart Band 10 ", "Xiaomi Smart Band 10 A1B2")
            .forEach { assertTrue(it, SmartBand10Name.matches(it)) }
        listOf(null, "", "Xiaomi Smart Band 9", "Xiaomi Smart Band 10 Pro", "Xiaomi Smart Band 100", "Smart Band 10", "Xiaomi Smart Band 10 ZZZZ")
            .forEach { assertFalse(it.toString(), SmartBand10Name.matches(it)) }
    }

    @Test
    fun bondedDevice_doesNotPrintIdentity() {
        assertEquals("BondedDevice", BondedDevice("02:00:00:00:00:10", "Xiaomi Smart Band 10").toString())
    }
}
