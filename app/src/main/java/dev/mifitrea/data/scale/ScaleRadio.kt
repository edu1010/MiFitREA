package dev.mifitrea.data.scale

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import androidx.annotation.RequiresApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

internal fun interface ScaleRadio {
    /** One cold stream scoped to the owner's address. No connection or discovery of other devices. */
    fun advertisements(address: String): Flow<ByteArray>
}

@RequiresApi(31)
internal class AndroidScaleRadio(private val context: Context) : ScaleRadio {
    private val service = ParcelUuid.fromString("0000FE95-0000-1000-8000-00805F9B34FB")

    @SuppressLint("MissingPermission") // Both permissions checked before start. Revocation can also interrupt stopScan.
    override fun advertisements(address: String): Flow<ByteArray> = callbackFlow {
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) throw SecurityException()
        val scanner = checkNotNull(context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner)
        val filter = ScanFilter.Builder().setDeviceAddress(address)
            .setServiceData(service, byteArrayOf()).build()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                try {
                    if (result.device.address != address) return
                    val data = result.scanRecord?.getServiceData(service) ?: return
                    if (data.size in 5..255) trySend(data.copyOf())
                } catch (_: SecurityException) {
                    close(SecurityException())
                }
            }

            override fun onScanFailed(errorCode: Int) { close(IllegalStateException()) }
        }
        try {
            scanner.startScan(listOf(filter), ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            awaitClose()
        } finally {
            try {
                scanner.stopScan(callback)
            } catch (_: SecurityException) {
                // Permission revoked by the OS.
            } catch (_: IllegalStateException) {
                // The user turned Bluetooth off.
            }
        }
    }
}
