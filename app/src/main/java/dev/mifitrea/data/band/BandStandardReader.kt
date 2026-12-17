package dev.mifitrea.data.band

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class BandReadState { SUCCESS, NO_LE_LINK, UNAVAILABLE, TIMEOUT, PERMISSION_REQUIRED }

/**
 * Resultado de una lectura estándar. [batteryPercent] es null si el servicio de batería no está
 * publicado, no admite lectura o la lectura falla; nunca se sustituye por 0.
 */
data class BandStandardResult(
    val state: BandReadState,
    val batteryPercent: Int? = null,
    val hasHeartRateService: Boolean = false,
    val hasFitnessMachineService: Boolean = false,
)

/**
 * Lectura puntual de servicios GATT estándar de la Xiaomi Smart Band 10 cuando ya existe un enlace LE.
 *
 * Orden: permiso, Bluetooth encendido, una única vinculada con [SmartBand10Name], enlace LE
 * comprobado (GATT conectado o isConnected(TRANSPORT_LE) público en la API 37+). Sólo entonces abre
 * un cliente GATT propio sin autoConnect, descubre servicios, lee Battery Level (0x2A19) si el
 * servicio 0x180F lo publica con la propiedad READ, e informa de la presencia de Heart Rate (0x180D)
 * y Fitness Machine (0x1826).
 *
 * No escribe, no se suscribe, no escanea, no usa UUID privados, no crea ni retira vínculos y no
 * llama a disconnect(): al terminar, fallar, agotar el plazo o cancelarse sólo cierra su propio
 * cliente con close(). Android gestiona la duración del enlace físico.
 */
class BandStandardReader internal constructor(
    private val port: BandGattPort,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) {
    constructor(context: Context) : this(AndroidBandGattPort(context.applicationContext))

    suspend fun read(): BandStandardResult {
        val band = try {
            if (!port.hasPermission()) return result(BandReadState.PERMISSION_REQUIRED)
            if (!port.isEnabled()) return result(BandReadState.NO_LE_LINK)
            val matches = port.bondedDevices().filter { SmartBand10Name.matches(it.name) }
            if (matches.size != 1) return result(BandReadState.UNAVAILABLE)
            val band = matches.single()
            if (!port.leLinkConfirmed(band)) return result(BandReadState.NO_LE_LINK)
            band
        } catch (e: SecurityException) {
            return permissionFailure()
        } catch (e: RuntimeException) {
            return result(BandReadState.UNAVAILABLE)
        }
        return session(band)
    }

    private suspend fun session(band: BondedDevice): BandStandardResult {
        val events = Channel<GattEvent>(Channel.UNLIMITED)
        val partial = Partial()
        var session: GattSession? = null
        try {
            val outcome = withTimeoutOrNull(timeout) {
                val s = port.open(band) { events.trySend(it) } ?: return@withTimeoutOrNull BandReadState.UNAVAILABLE
                session = s
                val connected = events.receive()
                if (connected !is GattEvent.Connection || !connected.connected) return@withTimeoutOrNull BandReadState.UNAVAILABLE
                if (!s.discoverServices()) return@withTimeoutOrNull BandReadState.UNAVAILABLE
                val discovered = awaitEvent<GattEvent.ServicesDiscovered>(events) ?: return@withTimeoutOrNull BandReadState.UNAVAILABLE
                if (!discovered.success) return@withTimeoutOrNull BandReadState.UNAVAILABLE
                val services = s.services()
                partial.heartRate = services.any { it.uuid == StandardGatt.HEART_RATE_SERVICE }
                partial.fitnessMachine = services.any { it.uuid == StandardGatt.FITNESS_MACHINE_SERVICE }
                if (StandardGatt.batteryReadable(services) && s.readBatteryLevel()) {
                    val read = awaitEvent<GattEvent.BatteryRead>(events) ?: return@withTimeoutOrNull BandReadState.UNAVAILABLE
                    if (read.success) partial.battery = StandardGatt.batteryPercent(read.value)
                }
                BandReadState.SUCCESS
            }
            return result(outcome ?: BandReadState.TIMEOUT, partial)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            return permissionFailure()
        } catch (e: RuntimeException) {
            return result(BandReadState.UNAVAILABLE, partial)
        } finally {
            // También en cancelación: sólo el cliente propio.
            session?.let { runCatching { it.close() } }
            events.close()
        }
    }

    /**
     * Espera el siguiente evento del tipo pedido. Una desconexión intermedia termina la lectura (null).
     */
    private suspend inline fun <reified T : GattEvent> awaitEvent(events: Channel<GattEvent>): T? {
        while (true) {
            when (val e = events.receive()) {
                is T -> return e
                is GattEvent.Connection -> if (!e.connected) return null
                else -> Unit
            }
        }
    }

    private fun permissionFailure(): BandStandardResult =
        result(if (runCatching { port.hasPermission() }.getOrDefault(false)) BandReadState.UNAVAILABLE else BandReadState.PERMISSION_REQUIRED)

    private class Partial {
        var battery: Int? = null
        var heartRate = false
        var fitnessMachine = false
    }

    private fun result(state: BandReadState, p: Partial? = null) = BandStandardResult(
        state = state,
        batteryPercent = p?.battery,
        hasHeartRateService = p?.heartRate ?: false,
        hasFitnessMachineService = p?.fitnessMachine ?: false,
    )

    companion object {
        val DEFAULT_TIMEOUT: Duration = 8.seconds
    }
}

/** UUID estándar del Bluetooth SIG. Ningún UUID privado. */
internal object StandardGatt {
    private fun sig(short: Int): UUID = UUID.fromString("0000" + short.toString(16).padStart(4, '0') + "-0000-1000-8000-00805f9b34fb")

    val BATTERY_SERVICE: UUID = sig(0x180F)
    val BATTERY_LEVEL: UUID = sig(0x2A19)
    val HEART_RATE_SERVICE: UUID = sig(0x180D)
    val FITNESS_MACHINE_SERVICE: UUID = sig(0x1826)

    /** BluetoothGattCharacteristic.PROPERTY_READ. */
    const val PROPERTY_READ = 0x02

    fun batteryReadable(services: List<ServiceInfo>): Boolean =
        services.filter { it.uuid == BATTERY_SERVICE }
            .flatMap { it.characteristics }
            .any { it.uuid == BATTERY_LEVEL && (it.properties and PROPERTY_READ) != 0 }

    /** Battery Level: un octeto sin signo, 0..100. Otro valor no se acepta. */
    fun batteryPercent(value: ByteArray?): Int? =
        value?.singleOrNull()?.toInt()?.and(0xFF)?.takeIf { it in 0..100 }
}

internal data class CharacteristicInfo(val uuid: UUID, val properties: Int)

internal data class ServiceInfo(val uuid: UUID, val characteristics: List<CharacteristicInfo>)

internal sealed interface GattEvent {
    data class Connection(val connected: Boolean) : GattEvent
    data class ServicesDiscovered(val success: Boolean) : GattEvent
    class BatteryRead(val success: Boolean, val value: ByteArray?) : GattEvent
}

/** Cliente GATT propio y temporal. */
internal interface GattSession {
    fun discoverServices(): Boolean
    fun services(): List<ServiceInfo>

    /** Lee sólo 0x2A19 del servicio 0x180F. false si no se ha podido iniciar. */
    fun readBatteryLevel(): Boolean

    /** close(), nunca disconnect(). */
    fun close()
}

internal interface BandGattPort {
    fun hasPermission(): Boolean
    fun isEnabled(): Boolean
    fun bondedDevices(): List<BondedDevice>

    /** Sólo evidencia positiva de un enlace LE ya existente. */
    fun leLinkConfirmed(device: BondedDevice): Boolean

    /** connectGatt sin autoConnect y con transporte LE. null si la plataforma no lo abre. */
    fun open(device: BondedDevice, onEvent: (GattEvent) -> Unit): GattSession?
}
