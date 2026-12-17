package dev.mifitrea.data.band

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.lang.reflect.InvocationTargetException

/**
 * Acceso Android para [BandStandardReader]. Reutiliza [AndroidBandLinkEnvironment] para permiso,
 * estado del adaptador y vínculos. Sólo usa APIs públicas: connectGatt sin autoConnect y con
 * TRANSPORT_LE, discoverServices, readCharacteristic y close. Ninguna escritura ni notificación.
 */
@SuppressLint("MissingPermission") // BandStandardReader comprueba el permiso antes de cada uso.
internal class AndroidBandGattPort(
    private val context: Context,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : BandGattPort {

    private val links = AndroidBandLinkEnvironment(context, sdkInt)

    override fun hasPermission() = links.hasPermission()

    /** Sin adaptador no hay enlace: el lector responde NO_LE_LINK. */
    override fun isEnabled() = links.isSupported() && links.isEnabled()

    override fun bondedDevices() = links.bondedDevices()

    override fun leLinkConfirmed(device: BondedDevice): Boolean {
        // getConnectedDevices(GATT) sólo enumera enlaces LE.
        if (links.gattConnected(device) == true) return true
        val d = device.handle as? BluetoothDevice ?: return false
        return isConnectedLe(d, sdkInt) == true
    }

    override fun open(device: BondedDevice, onEvent: (GattEvent) -> Unit): GattSession? {
        val d = device.handle as? BluetoothDevice ?: return null
        val gatt = d.connectGatt(context, false, Callback(onEvent, sdkInt), BluetoothDevice.TRANSPORT_LE) ?: return null
        return Session(gatt)
    }

    private class Callback(private val onEvent: (GattEvent) -> Unit, private val sdkInt: Int) : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            onEvent(GattEvent.Connection(status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED))
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            onEvent(GattEvent.ServicesDiscovered(status == BluetoothGatt.GATT_SUCCESS))
        }

        // API 33+: la plataforma llama a esta variante.
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (characteristic.uuid == StandardGatt.BATTERY_LEVEL) {
                onEvent(GattEvent.BatteryRead(status == BluetoothGatt.GATT_SUCCESS, value.copyOf()))
            }
        }

        @Deprecated("Sólo para API < 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (sdkInt >= 33) return
            if (characteristic.uuid == StandardGatt.BATTERY_LEVEL) {
                onEvent(GattEvent.BatteryRead(status == BluetoothGatt.GATT_SUCCESS, characteristic.value?.copyOf()))
            }
        }
    }

    private class Session(private val gatt: BluetoothGatt) : GattSession {
        override fun discoverServices() = gatt.discoverServices()

        override fun services(): List<ServiceInfo> =
            gatt.services.orEmpty().map { s ->
                ServiceInfo(s.uuid, s.characteristics.orEmpty().map { CharacteristicInfo(it.uuid, it.properties) })
            }

        override fun readBatteryLevel(): Boolean {
            val c = gatt.getService(StandardGatt.BATTERY_SERVICE)?.getCharacteristic(StandardGatt.BATTERY_LEVEL) ?: return false
            if ((c.properties and BluetoothGattCharacteristic.PROPERTY_READ) == 0) return false
            return gatt.readCharacteristic(c)
        }

        override fun close() = gatt.close()
    }

    internal companion object {
        /**
         * BluetoothDevice.isConnected(int) público desde la API 37, buscado con getMethod para
         * compilar con compileSdk 36. Sin setAccessible ni APIs ocultas.
         */
        fun isConnectedLe(device: BluetoothDevice, sdkInt: Int): Boolean? {
            if (sdkInt < AndroidBandLinkEnvironment.API_IS_CONNECTED) return null
            val m = runCatching { BluetoothDevice::class.java.getMethod("isConnected", Int::class.javaPrimitiveType) }
                .getOrNull()?.takeIf { it.returnType == Boolean::class.javaPrimitiveType } ?: return null
            return try {
                m.invoke(device, BluetoothDevice.TRANSPORT_LE) as? Boolean
            } catch (e: InvocationTargetException) {
                (e.cause as? SecurityException)?.let { throw it }
                null
            } catch (e: ReflectiveOperationException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}
