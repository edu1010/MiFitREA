package dev.mifitrea.data.band

import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Observa el enlace con la Xiaomi Smart Band 10 entre los dispositivos ya vinculados.
 *
 * Mientras se recoge el flujo hay un receptor de difusiones registrado; al cancelar la recogida se
 * retira. No guarda ni expone direcciones: el dispositivo sólo se conserva en memoria mientras el
 * flujo está activo, para relacionar los avisos ACL con la pulsera identificada.
 *
 * Prioridad de evidencias, una vez identificada una única pulsera:
 * 1. API 37+: BluetoothDevice.isConnected(transport) público, BR/EDR y LE. Es el estado actual y
 *    vale también para conexiones anteriores a la suscripción.
 * 2. BluetoothManager.getConnectedDevices(GATT): sólo cuenta si la pulsera figura. Su ausencia no
 *    prueba desconexión (Mi Fitness usa RFCOMM clásico durante la sincronización).
 * 3. ACTION_ACL_CONNECTED / ACTION_ACL_DISCONNECTED recibidos mientras fluye.
 * Sin ninguna evidencia el estado es [BandLinkState.BONDED].
 *
 * La concesión de un permiso no genera difusión: la interfaz debe volver a recoger el flujo al
 * reanudarse (p. ej. collectAsStateWithLifecycle).
 */
class BandLinkMonitor internal constructor(
    private val env: BandLinkEnvironment,
    private val matcher: (String?) -> Boolean = SmartBand10Name::matches,
) {
    constructor(context: Context) : this(AndroidBandLinkEnvironment(context.applicationContext))

    fun observe(): Flow<BandLinkState> = callbackFlow {
        val session = Session(env, matcher)
        val supported = runCatching { env.isSupported() }.getOrDefault(false)
        if (!supported) {
            trySend(BandLinkState.UNSUPPORTED)
            awaitClose { }
            return@callbackFlow
        }
        // Registrar antes de la primera evaluación para no perder un cambio intermedio.
        val registration = try {
            env.listen { event -> trySend(session.onEvent(event)) }
        } catch (e: RuntimeException) {
            null
        }
        if (registration == null) {
            trySend(BandLinkState.UNAVAILABLE)
            awaitClose { session.clear() }
            return@callbackFlow
        }
        trySend(session.evaluate())
        awaitClose {
            runCatching { registration.close() }
            session.clear()
        }
    }.conflate().distinctUntilChanged()

    /** Estado de una recogida. Los avisos llegan en el hilo principal; la evaluación inicial no. */
    private class Session(private val env: BandLinkEnvironment, private val matcher: (String?) -> Boolean) {
        /** Último ACL observado de la pulsera identificada, por identidad del dispositivo. */
        private val acl = HashMap<Any, Boolean>()

        @Synchronized
        fun onEvent(event: LinkEvent): BandLinkState {
            when (event) {
                is LinkEvent.AdapterState -> acl.clear()
                is LinkEvent.Acl -> {
                    val isBand = runCatching { matches().any { it.handle == event.handle } }.getOrDefault(false)
                    if (isBand) acl[event.handle] = event.connected
                }
                LinkEvent.BondChanged, LinkEvent.NameChanged -> Unit
            }
            return evaluate()
        }

        @Synchronized
        fun clear() = acl.clear()

        private fun matches(): List<BondedDevice> = env.bondedDevices().filter { matcher(it.name) }

        @Synchronized
        fun evaluate(): BandLinkState = try {
            when {
                !env.isSupported() -> BandLinkState.UNSUPPORTED
                !env.hasPermission() -> BandLinkState.PERMISSION_REQUIRED.also { acl.clear() }
                !env.isEnabled() -> BandLinkState.OFF.also { acl.clear() }
                else -> {
                    val found = matches()
                    acl.keys.retainAll(found.map { it.handle }.toSet())
                    when (found.size) {
                        0 -> BandLinkState.NOT_FOUND
                        1 -> linkOf(found.single())
                        else -> BandLinkState.AMBIGUOUS
                    }
                }
            }
        } catch (e: SecurityException) {
            acl.clear()
            if (runCatching { env.hasPermission() }.getOrDefault(false)) BandLinkState.UNAVAILABLE
            else BandLinkState.PERMISSION_REQUIRED
        } catch (e: RuntimeException) {
            BandLinkState.UNAVAILABLE
        }

        private fun linkOf(band: BondedDevice): BandLinkState {
            env.currentConnection(band)?.let { return if (it) BandLinkState.CONNECTED else BandLinkState.DISCONNECTED }
            if (env.gattConnected(band) == true) return BandLinkState.CONNECTED
            return when (acl[band.handle]) {
                true -> BandLinkState.CONNECTED
                false -> BandLinkState.DISCONNECTED
                null -> BandLinkState.BONDED
            }
        }
    }
}

/**
 * Nombre Bluetooth de la Xiaomi Smart Band 10, con un sufijo opcional de cuatro caracteres
 * hexadecimales. Excluye otras generaciones y variantes («Pro», «Active»…). El nombre no es una
 * prueba criptográfica de identidad: otro aparato podría anunciarse igual. Verificar en el Pixel el
 * nombre exacto que guarda el vínculo.
 */
object SmartBand10Name {
    private val pattern = Regex("""^Xiaomi Smart Band 10(?: [0-9A-F]{4})?$""", RegexOption.IGNORE_CASE)

    fun matches(name: String?): Boolean = name != null && pattern.matches(name.trim())
}

/** Dispositivo vinculado con un identificador opaco. No expone la dirección ni la imprime. */
class BondedDevice internal constructor(internal val handle: Any, val name: String?) {
    override fun equals(other: Any?) = other is BondedDevice && other.handle == handle
    override fun hashCode() = handle.hashCode()
    override fun toString() = "BondedDevice"
}

internal sealed interface LinkEvent {
    data class AdapterState(val on: Boolean) : LinkEvent
    class Acl(val handle: Any, val connected: Boolean) : LinkEvent
    data object BondChanged : LinkEvent
    data object NameChanged : LinkEvent
}

/** Acceso de sólo lectura a la plataforma. Sustituible en pruebas. */
internal interface BandLinkEnvironment {
    fun isSupported(): Boolean
    fun hasPermission(): Boolean
    fun isEnabled(): Boolean
    fun bondedDevices(): List<BondedDevice>

    /** Estado actual público (API 37+). null si la consulta no existe o no responde. */
    fun currentConnection(device: BondedDevice): Boolean?

    /** true si figura entre los conectados por GATT; null en otro caso (ausencia no es desconexión). */
    fun gattConnected(device: BondedDevice): Boolean?

    /** Registra el receptor; cerrar el resultado lo retira. */
    fun listen(onEvent: (LinkEvent) -> Unit): AutoCloseable
}
