package dev.mifitrea.data.band

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Implementación con APIs públicas de sólo lectura. No escanea, no conecta, no crea ni retira
 * vínculos y no lee direcciones como texto.
 *
 * Permisos: BLUETOOTH hasta la API 30 (normal) y BLUETOOTH_CONNECT desde la 31 (en tiempo de
 * ejecución). Cada consulta protegida comprueba antes el permiso en [BandLinkMonitor]; si se retira
 * entre medias, la SecurityException se propaga y el monitor responde PERMISSION_REQUIRED.
 */
@SuppressLint("MissingPermission") // Comprobado en hasPermission() antes de cada evaluación.
internal class AndroidBandLinkEnvironment(
    private val context: Context,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : BandLinkEnvironment {

    private val manager: BluetoothManager? get() = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    override fun isSupported(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) && adapter != null

    override fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, requiredPermission(sdkInt)) == PackageManager.PERMISSION_GRANTED

    override fun isEnabled(): Boolean = adapter?.state == BluetoothAdapter.STATE_ON

    override fun bondedDevices(): List<BondedDevice> =
        adapter?.bondedDevices.orEmpty().map { BondedDevice(it, it.name) }

    override fun currentConnection(device: BondedDevice): Boolean? {
        if (sdkInt < API_IS_CONNECTED) return null
        val d = device.handle as? BluetoothDevice ?: return null
        val method = isConnectedMethod ?: return null
        val bredr = query(method, d, BluetoothDevice.TRANSPORT_BREDR)
        val le = query(method, d, BluetoothDevice.TRANSPORT_LE)
        return when {
            bredr == true || le == true -> true
            bredr == false && le == false -> false
            else -> null
        }
    }

    override fun gattConnected(device: BondedDevice): Boolean? {
        val d = device.handle as? BluetoothDevice ?: return null
        val connected = try {
            manager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty()
        } catch (e: SecurityException) {
            throw e
        } catch (e: RuntimeException) {
            return null
        }
        return if (d in connected) true else null
    }

    override fun listen(onEvent: (LinkEvent) -> Unit): AutoCloseable {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                eventOf(intent)?.let(onEvent)
            }
        }
        // Difusiones protegidas que sólo envía el sistema. RECEIVER_EXPORTED porque, por debajo de la
        // API 33, NOT_EXPORTED de ContextCompat exige un permiso que el proceso Bluetooth no tiene.
        ContextCompat.registerReceiver(context, receiver, FILTER, ContextCompat.RECEIVER_EXPORTED)
        return AutoCloseable { runCatching { context.unregisterReceiver(receiver) } }
    }

    internal companion object {
        /** Primera API con BluetoothDevice.isConnected(int) público (Android 17). */
        const val API_IS_CONNECTED = 37

        /** Literales para no depender de constantes de API posteriores a minSdk. */
        fun requiredPermission(sdkInt: Int): String =
            if (sdkInt >= 31) "android.permission.BLUETOOTH_CONNECT" else "android.permission.BLUETOOTH"

        val FILTER = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
        }

        fun eventOf(intent: Intent): LinkEvent? = when (intent.action) {
            BluetoothAdapter.ACTION_STATE_CHANGED ->
                LinkEvent.AdapterState(intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_ON)
            BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED ->
                IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    ?.let { LinkEvent.Acl(it, intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) }
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> LinkEvent.BondChanged
            BluetoothDevice.ACTION_NAME_CHANGED -> LinkEvent.NameChanged
            else -> null
        }

        /**
         * Método público de la API 37, buscado con getMethod (sólo miembros públicos) para compilar
         * con compileSdk 36. Sin setAccessible ni APIs ocultas; sólo se usa con sdkInt ≥ 37.
         */
        private val isConnectedMethod: Method? by lazy {
            runCatching { BluetoothDevice::class.java.getMethod("isConnected", Int::class.javaPrimitiveType) }
                .getOrNull()
                ?.takeIf { it.returnType == Boolean::class.javaPrimitiveType }
        }

        private fun query(method: Method, device: BluetoothDevice, transport: Int): Boolean? = try {
            method.invoke(device, transport) as? Boolean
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
