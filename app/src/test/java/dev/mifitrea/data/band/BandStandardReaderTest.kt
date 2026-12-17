package dev.mifitrea.data.band

import android.bluetooth.BluetoothGattCharacteristic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/** Puerto y cliente GATT sintéticos. Identificadores opacos; ninguna dirección ni UUID privado. */
@OptIn(ExperimentalCoroutinesApi::class)
class BandStandardReaderTest {

    private class FakeSession(private val port: FakePort) : GattSession {
        var closes = 0
        var batteryReads = 0

        override fun discoverServices(): Boolean {
            port.discoverCalls++
            if (!port.discoverStarts) return false
            port.discoverResult?.let { port.emit(GattEvent.ServicesDiscovered(it)) }
            return true
        }

        override fun services() = port.services

        override fun readBatteryLevel(): Boolean {
            batteryReads++
            port.batteryAnswer?.let { (ok, v) -> port.emit(GattEvent.BatteryRead(ok, v)) }
            return true
        }

        override fun close() {
            closes++
        }
    }

    private class FakePort : BandGattPort {
        var permitted = true
        var enabled = true
        var bonded = listOf(BondedDevice("band", "Xiaomi Smart Band 10"))
        var leLink = true
        var openFails = false
        var openThrows: RuntimeException? = null
        /** Evento de conexión al abrir; null = no llega nunca. */
        var connectEvent: GattEvent? = GattEvent.Connection(true)
        var discoverStarts = true
        var discoverResult: Boolean? = true
        var services = listOf<ServiceInfo>()
        var batteryAnswer: Pair<Boolean, ByteArray?>? = true to byteArrayOf(87)
        var opens = 0
        var discoverCalls = 0
        var session: FakeSession? = null
        private var sink: ((GattEvent) -> Unit)? = null

        override fun hasPermission() = permitted
        override fun isEnabled() = enabled
        override fun bondedDevices() = bonded
        override fun leLinkConfirmed(device: BondedDevice) = leLink
        override fun open(device: BondedDevice, onEvent: (GattEvent) -> Unit): GattSession? {
            opens++
            openThrows?.let { throw it }
            if (openFails) return null
            sink = onEvent
            connectEvent?.let(onEvent)
            return FakeSession(this).also { session = it }
        }

        fun emit(e: GattEvent) = sink!!.invoke(e)
    }

    private fun sig(short: Int) = UUID.fromString("0000" + short.toString(16).padStart(4, '0') + "-0000-1000-8000-00805f9b34fb")
    private val read = BluetoothGattCharacteristic.PROPERTY_READ
    private val notify = BluetoothGattCharacteristic.PROPERTY_NOTIFY

    private fun battery(props: Int = read) = ServiceInfo(sig(0x180F), listOf(CharacteristicInfo(sig(0x2A19), props)))
    private val heartRate = ServiceInfo(sig(0x180D), listOf(CharacteristicInfo(sig(0x2A37), notify)))
    private val fitness = ServiceInfo(sig(0x1826), emptyList())
    private val vendor = ServiceInfo(UUID.fromString("12345678-0000-4000-8000-000000000000"), listOf(CharacteristicInfo(sig(0x2A19), read)))

    private fun reader(port: FakePort) = BandStandardReader(port, timeout = 2.seconds)

    // --- Condiciones previas: no se abre ningún cliente ---

    @Test
    fun withoutPermission_doesNotOpen() = runTest {
        val p = FakePort().apply { permitted = false }
        assertEquals(BandStandardResult(BandReadState.PERMISSION_REQUIRED), reader(p).read())
        assertEquals(0, p.opens)
    }

    @Test
    fun bluetoothOff_isNoLeLink() = runTest {
        val p = FakePort().apply { enabled = false }
        assertEquals(BandReadState.NO_LE_LINK, reader(p).read().state)
        assertEquals(0, p.opens)
    }

    @Test
    fun bondedWithoutLeLink_doesNotConnect() = runTest {
        val p = FakePort().apply { leLink = false }
        assertEquals(BandStandardResult(BandReadState.NO_LE_LINK), reader(p).read())
        assertEquals(0, p.opens)
    }

    @Test
    fun noneOrSeveralBands_unavailable() = runTest {
        val none = FakePort().apply { bonded = listOf(BondedDevice("x", "Xiaomi Smart Band 9")) }
        val two = FakePort().apply { bonded = listOf(BondedDevice("a", "Xiaomi Smart Band 10"), BondedDevice("b", "Xiaomi Smart Band 10 A1B2")) }
        assertEquals(BandReadState.UNAVAILABLE, reader(none).read().state)
        assertEquals(BandReadState.UNAVAILABLE, reader(two).read().state)
        assertEquals(0, none.opens + two.opens)
    }

    // --- Lectura ---

    @Test
    fun readsBatteryAndReportsStandardServices() = runTest {
        val p = FakePort().apply { services = listOf(battery(), heartRate, fitness, vendor) }
        assertEquals(BandStandardResult(BandReadState.SUCCESS, 87, hasHeartRateService = true, hasFitnessMachineService = true), reader(p).read())
        assertEquals(1, p.session!!.batteryReads)
        assertEquals(1, p.session!!.closes)
    }

    @Test
    fun batteryWithoutReadProperty_isNotRead() = runTest {
        val p = FakePort().apply { services = listOf(battery(props = notify), heartRate) }
        val r = reader(p).read()
        assertEquals(BandStandardResult(BandReadState.SUCCESS, null, hasHeartRateService = true), r)
        assertEquals(0, p.session!!.batteryReads)
    }

    @Test
    fun batteryLevelInOtherService_isIgnored() = runTest {
        val p = FakePort().apply { services = listOf(vendor) }
        assertEquals(BandStandardResult(BandReadState.SUCCESS), reader(p).read())
        assertEquals(0, p.session!!.batteryReads)
    }

    @Test
    fun invalidOrFailedBattery_isAbsentNotZero() = runTest {
        val out = FakePort().apply { services = listOf(battery()); batteryAnswer = true to byteArrayOf(101) }
        assertNull(reader(out).read().batteryPercent)
        val empty = FakePort().apply { services = listOf(battery()); batteryAnswer = true to ByteArray(0) }
        assertNull(reader(empty).read().batteryPercent)
        val failed = FakePort().apply { services = listOf(battery()); batteryAnswer = false to byteArrayOf(50) }
        val r = reader(failed).read()
        assertEquals(BandReadState.SUCCESS, r.state)
        assertNull(r.batteryPercent)
        assertEquals(0, StandardGatt.batteryPercent(byteArrayOf(0)))
        assertEquals(100, StandardGatt.batteryPercent(byteArrayOf(100)))
        assertNull(StandardGatt.batteryPercent(byteArrayOf(-1)))
        assertNull(StandardGatt.batteryPercent(byteArrayOf(50, 0)))
    }

    // --- Fallos y cierre ---

    @Test
    fun connectionRefused_unavailableAndClosed() = runTest {
        val p = FakePort().apply { connectEvent = GattEvent.Connection(false) }
        assertEquals(BandReadState.UNAVAILABLE, reader(p).read().state)
        assertEquals(1, p.session!!.closes)
        assertEquals(0, p.discoverCalls)
    }

    @Test
    fun openReturnsNull_unavailable() = runTest {
        val p = FakePort().apply { openFails = true }
        assertEquals(BandReadState.UNAVAILABLE, reader(p).read().state)
    }

    @Test
    fun discoveryFailure_unavailableAndClosed() = runTest {
        val notStarted = FakePort().apply { discoverStarts = false }
        assertEquals(BandReadState.UNAVAILABLE, reader(notStarted).read().state)
        assertEquals(1, notStarted.session!!.closes)
        val failed = FakePort().apply { discoverResult = false }
        assertEquals(BandReadState.UNAVAILABLE, reader(failed).read().state)
        assertEquals(1, failed.session!!.closes)
    }

    @Test
    fun noConnectionEvent_timesOutAndClosesOwnClient() = runTest {
        val p = FakePort().apply { connectEvent = null }
        assertEquals(BandStandardResult(BandReadState.TIMEOUT), reader(p).read())
        assertEquals(1, p.session!!.closes)
    }

    @Test
    fun batteryNeverAnswers_timeoutKeepsServicePresence() = runTest {
        val p = FakePort().apply { services = listOf(battery(), heartRate); batteryAnswer = null }
        val r = reader(p).read()
        assertEquals(BandStandardResult(BandReadState.TIMEOUT, null, hasHeartRateService = true), r)
        assertEquals(1, p.session!!.closes)
    }

    @Test
    fun disconnectDuringDiscovery_unavailable() = runTest {
        val p = FakePort().apply { discoverResult = null }
        val result = CompletableDeferred<BandStandardResult>()
        launch { result.complete(reader(p).read()) }
        runCurrent()
        p.emit(GattEvent.Connection(false))
        advanceUntilIdle()
        assertEquals(BandReadState.UNAVAILABLE, result.await().state)
        assertEquals(1, p.session!!.closes)
    }

    @Test
    fun cancellation_closesOwnClientAndPropagates() = runTest {
        val p = FakePort().apply { connectEvent = null }
        var finished = false
        val job = launch { reader(p).read(); finished = true }
        runCurrent()
        job.cancel()
        advanceUntilIdle()
        assertTrue(job.isCancelled)
        assertFalse(finished)
        assertEquals(1, p.session!!.closes)
    }

    @Test
    fun securityException_mapsByPermissionState() = runTest {
        val revoked = object : BandGattPort by FakePort() {
            var calls = 0
            override fun hasPermission() = calls++ == 0
            override fun leLinkConfirmed(device: BondedDevice): Boolean = throw SecurityException("retirado")
        }
        assertEquals(BandReadState.PERMISSION_REQUIRED, BandStandardReader(revoked).read().state)
        val still = FakePort().apply { openThrows = SecurityException("x") }
        assertEquals(BandReadState.UNAVAILABLE, reader(still).read().state)
    }

    @Test
    fun standardUuids_areSigBase() {
        assertEquals(UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb"), StandardGatt.BATTERY_SERVICE)
        assertEquals(UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb"), StandardGatt.BATTERY_LEVEL)
        assertEquals(UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb"), StandardGatt.HEART_RATE_SERVICE)
        assertEquals(UUID.fromString("00001826-0000-1000-8000-00805f9b34fb"), StandardGatt.FITNESS_MACHINE_SERVICE)
        assertEquals(BluetoothGattCharacteristic.PROPERTY_READ, StandardGatt.PROPERTY_READ)
    }
}
