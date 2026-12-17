package dev.mifitrea.data.band

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Entorno Android con sombras de Robolectric (SDK 34). Dirección sintética de administración local,
 * sólo para crear el objeto; nunca se lee como texto en el código probado.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidBandLinkEnvironmentTest {

    private lateinit var app: Application
    private lateinit var adapter: BluetoothAdapter
    private lateinit var band: BluetoothDevice

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH, true)
        shadowOf(app).grantPermissions("android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH")
        adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)
        band = adapter.getRemoteDevice("02:00:00:00:00:10")
        shadowOf(band).setName("Xiaomi Smart Band 10")
        shadowOf(adapter).setBondedDevices(setOf(band))
    }

    private fun env(sdk: Int = 34) = AndroidBandLinkEnvironment(app, sdk)

    @Test
    fun readsBondedNameWithPermission() {
        val e = env()
        assertTrue(e.isSupported())
        assertTrue(e.hasPermission())
        assertTrue(e.isEnabled())
        assertEquals(listOf("Xiaomi Smart Band 10"), e.bondedDevices().map { it.name })
    }

    @Test
    fun permissionDependsOnApi() {
        assertEquals("android.permission.BLUETOOTH", AndroidBandLinkEnvironment.requiredPermission(30))
        assertEquals("android.permission.BLUETOOTH_CONNECT", AndroidBandLinkEnvironment.requiredPermission(31))
        shadowOf(app).denyPermissions("android.permission.BLUETOOTH_CONNECT")
        assertFalse(env(34).hasPermission())
        assertTrue(env(30).hasPermission())
    }

    @Test
    fun adapterOff_isNotEnabled() {
        shadowOf(adapter).setEnabled(false)
        assertFalse(env().isEnabled())
    }

    @Test
    fun publicIsConnected_notUsedBeforeApi37() {
        val device = env().bondedDevices().single()
        assertNull(env(34).currentConnection(device))
        assertEquals(37, AndroidBandLinkEnvironment.API_IS_CONNECTED)
    }

    @Test
    fun receiver_deliversAclAndIsRemovedOnClose() {
        val events = mutableListOf<LinkEvent>()
        val before = shadowOf(app).registeredReceivers.size
        val registration = env().listen { events += it }
        assertEquals(before + 1, shadowOf(app).registeredReceivers.size)

        app.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_CONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, band))
        app.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, band))
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF))
        shadowOf(Looper.getMainLooper()).idle()

        val acl = events.filterIsInstance<LinkEvent.Acl>()
        assertEquals(listOf(true, false), acl.map { it.connected })
        assertEquals(band, acl.first().handle)
        assertEquals(LinkEvent.AdapterState(on = false), events.last())

        registration.close()
        assertEquals(before, shadowOf(app).registeredReceivers.size)
        app.sendBroadcast(Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, events.size)
        // Cerrar dos veces no falla.
        registration.close()
    }

    @Test
    fun unknownIntent_isIgnored() {
        assertNull(AndroidBandLinkEnvironment.eventOf(Intent("org.example.OTRA")))
        assertNull(AndroidBandLinkEnvironment.eventOf(Intent(BluetoothDevice.ACTION_ACL_CONNECTED)))
    }
}
