package dev.mifitrea.data.scaleprotocol.strict

import dev.mifitrea.data.scaleprotocol.*

import java.time.Duration
import java.time.Instant

/*
 * Objeto de pesada 0x6E16 de los anuncios MiBeacon de la báscula S400, ya descifrados. Lógica pura.
 *
 * Disposición según fuentes públicas (ESPHome, xiaomi-ble), reescrita a partir de su descripción. No se ha
 * contrastado con la unidad del usuario (yunmai.scales.ms104): nada de aquí acredita que ms104 emita este objeto.
 *
 * Datos del objeto (9 bytes, little-endian):
 *  - d[0]: perfil (ranura de usuario en la báscula; las fuentes citan 1–5, aquí se conserva el valor bruto).
 *  - d[1..4] u32: bits 0–10 peso en décimas de kg; bits 11–17 pulso − 50; bits 18–31 impedancia en décimas de Ω.
 *  - d[5..8] u32: marca UNIX del reloj de la báscula (0 = ausente). Puede ser incorrecta si nadie ajustó la hora.
 *
 * Secuencia descrita por las fuentes: primero un paquete con peso, pulso e impedancia de 50 kHz; si la persona está
 * descalza, después otro con peso y pulso a 0 e impedancia de 250 kHz. Con calcetines sólo llega peso. Todo a 0
 * indica que la persona se ha bajado. Peso 0x7FF significa "sin peso" en la variante Pro.
 *
 * No se calcula ninguna métrica de composición corporal aquí.
 */

const val S400_WEIGHT_OBJECT_ID = 0x6E16

/** Product ID MiBeacon asociados a la S400 en xiaomi-ble. Informativo: no se sabe cuál emite ms104. */
object PublicS400ProductIds {
    /** MJTZC01YM. */
    val standard: Set<Int> = setOf(0x30D9, 0x3BD5, 0x48CF, 0x4FC2)
    /** MJTZC03YM (Pro). */
    val pro: Set<Int> = setOf(0x4B05, 0x78BD)
    fun isListed(productId: Int) = productId in standard || productId in pro
}

enum class S400PacketKind {
    /** Trae peso. Si trae impedancia, las fuentes la atribuyen a 50 kHz. */
    MEASUREMENT,
    /** Peso y pulso a 0 con impedancia: según las fuentes, la de 250 kHz que completa una pesada descalza. */
    HIGH_FREQUENCY_IMPEDANCE,
}

/** Paquete 0x6E16 interpretado. Valores en unidades brutas exactas; los Double son derivados. */
class S400Packet internal constructor(
    val profile: Int,
    /** Décimas de kg; null = sin peso. */
    val weightTenthsKg: Int?,
    val heartRateBpm: Int?,
    /** Décimas de Ω; null = sin impedancia. */
    val impedanceTenthsOhm: Int?,
    val deviceEpochSeconds: Long?,
    val kind: S400PacketKind,
    content: ByteArray,
) {
    private val bytes = content.copyOf()
    internal val contentKey: String get() = bytes.joinToString("") { "%02x".format(it) }

    val weightKg: Double? get() = weightTenthsKg?.let { it / 10.0 }
    val impedanceOhm: Double? get() = impedanceTenthsOhm?.let { it / 10.0 }

    override fun toString() = "S400Packet($kind, perfil $profile)"
}

sealed interface S400ReadResult {
    data class Packet(val packet: S400Packet) : S400ReadResult
    /** El anuncio no contiene el objeto de pesada (reposo u otro objeto). */
    data object NoWeightObject : S400ReadResult
    /** Sin peso ni impedancia: la persona se ha bajado o la báscula no mide. Cierra una pesada pendiente. */
    data object SteppedOff : S400ReadResult
    data class Malformed(val reason: Reason) : S400ReadResult {
        enum class Reason {
            LENGTH,
            /** Más de un objeto 0x6E16 en el mismo anuncio: no se elige ninguno. */
            MULTIPLE_OBJECTS,
            /** Pulso sin peso, o pulso fuera del intervalo documentado (raw 127). */
            INCONSISTENT,
        }
    }
}

object S400ObjectReader {

    private const val LENGTH = 9
    private const val NO_WEIGHT_PRO = 0x7FF

    fun read(decrypted: MiBeaconDecryptResult.Decrypted): S400ReadResult {
        val found = decrypted.objects.filter { it.id == S400_WEIGHT_OBJECT_ID }
        if (found.isEmpty()) return S400ReadResult.NoWeightObject
        if (found.size > 1) return S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.MULTIPLE_OBJECTS)
        return readData(found.single().data)
    }

    internal fun readData(d: ByteArray): S400ReadResult {
        if (d.size != LENGTH) return S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.LENGTH)
        val profile = d[0].toInt() and 0xFF
        val packed = u32le(d, 1)
        val time = u32le(d, 5)
        val weightRaw = (packed and 0x7FF).toInt()
        val hrRaw = ((packed ushr 11) and 0x7F).toInt()
        val impRaw = ((packed ushr 18) and 0x3FFF).toInt()

        val weight = weightRaw.takeIf { it != 0 && it != NO_WEIGHT_PRO }
        if (hrRaw == 127) return S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.INCONSISTENT)
        val hr = hrRaw.takeIf { it != 0 }?.let { it + 50 }
        val imp = impRaw.takeIf { it != 0 }
        val kind = when {
            weight != null -> S400PacketKind.MEASUREMENT
            hr != null -> return S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.INCONSISTENT)
            imp != null -> S400PacketKind.HIGH_FREQUENCY_IMPEDANCE
            else -> return S400ReadResult.SteppedOff
        }
        return S400ReadResult.Packet(S400Packet(profile, weight, hr, imp, time.takeIf { it != 0L }, kind, d))
    }

    private fun u32le(b: ByteArray, at: Int): Long =
        (0 until 4).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xFF) shl (8 * i)) }
}

/**
 * Paquete recibido. [deviceRef] es una referencia local opaca del aparato (nunca la MAC). [receivedAt] es la hora
 * del teléfono al recibirlo; [frameCounter] el contador de la trama MiBeacon.
 */
class S400Observation(
    val deviceRef: String,
    val productId: Int,
    val frameCounter: Int,
    val receivedAt: Instant,
    val packet: S400Packet,
) {
    init {
        require(deviceRef.isNotBlank()) { "referencia de aparato vacía" }
        require(frameCounter in 0..255) { "contador de trama de un byte" }
    }

    companion object {
        fun of(deviceRef: String, frame: MiBeaconFrame, receivedAt: Instant, packet: S400Packet) =
            S400Observation(deviceRef, frame.productId, frame.frameCounter, receivedAt, packet)
    }

    override fun toString() = "S400Observation(counter $frameCounter, $packet)"
}

enum class S400WeighingStatus {
    /** Peso, impedancia de 50 kHz e impedancia de 250 kHz emparejadas. */
    COMPLETE,
    /** Sólo peso (y pulso si llegó): pesada con calcetines o sin contacto. Estable según las fuentes. */
    WEIGHT_ONLY,
    /** Llegó peso e impedancia de 50 kHz pero no la de 250 kHz antes de bajarse, caducar o empezar otra pesada. */
    PARTIAL,
}

data class S400Weighing(
    val deviceRef: String,
    val productId: Int,
    val profile: Int,
    val weightTenthsKg: Int,
    val heartRateBpm: Int?,
    val impedance50kTenthsOhm: Int?,
    val impedance250kTenthsOhm: Int?,
    val deviceEpochSeconds: Long?,
    /** Hora del teléfono del primer paquete de la pesada. */
    val receivedAt: Instant,
    val status: S400WeighingStatus,
) {
    val weightKg: Double get() = weightTenthsKg / 10.0
    val impedance50kOhm: Double? get() = impedance50kTenthsOhm?.let { it / 10.0 }
    val impedance250kOhm: Double? get() = impedance250kTenthsOhm?.let { it / 10.0 }
}

sealed interface S400Event {
    data class Weighing(val weighing: S400Weighing) : S400Event
    /** Repetición de un paquete ya visto (mismo contenido): se ignora. */
    data class Duplicate(val frameCounter: Int) : S400Event
    data class Conflict(val reason: Reason, val frameCounter: Int) : S400Event {
        enum class Reason {
            /** Mismo contador con contenido distinto dentro de la ventana: no se usa ninguno de los dos. */
            COUNTER_REUSED,
            /** Impedancia de 250 kHz para otro perfil que el de la pesada pendiente. */
            PROFILE_MISMATCH,
            /** Las marcas de la báscula de ambos paquetes se separan más que la ventana de emparejado. */
            DEVICE_TIME_MISMATCH,
        }
    }
    /** Impedancia de 250 kHz sin pesada pendiente compatible: no se asocia a nada. */
    data class Unpaired(val frameCounter: Int) : S400Event
}

/**
 * Agrupa paquetes 0x6E16 en pesadas. Sólo empareja paquetes del mismo aparato ([S400Observation.deviceRef] y
 * productId), mismo perfil y dentro de [pairWindow]. No es seguro entre hilos: un único consumidor del escaneo.
 *
 * Límites: si la báscula no pone hora y la misma persona repite exactamente la misma pesada dentro de
 * [dedupWindow], la segunda se toma como repetición. El emparejado de 50 y 250 kHz por orden de llegada procede de
 * fuentes públicas y no se ha observado en ms104.
 */
class S400WeighingAssembler(
    private val pairWindow: Duration = Duration.ofSeconds(30),
    private val dedupWindow: Duration = Duration.ofSeconds(60),
) {
    init {
        require(!pairWindow.isNegative && !pairWindow.isZero) { "ventana de emparejado positiva" }
        require(!dedupWindow.isNegative && !dedupWindow.isZero) { "ventana de duplicados positiva" }
    }

    private data class DeviceId(val ref: String, val productId: Int)
    private class Seen(val counter: Int, val content: String, val at: Instant)
    private class Pending(val obs: S400Observation)

    private val pending = HashMap<DeviceId, Pending>()
    private val seen = HashMap<DeviceId, ArrayDeque<Seen>>()

    fun accept(obs: S400Observation): List<S400Event> {
        val id = DeviceId(obs.deviceRef, obs.productId)
        val out = ArrayList<S400Event>()
        expire(obs.receivedAt, out)

        val history = seen.getOrPut(id) { ArrayDeque() }
        history.removeAll { Duration.between(it.at, obs.receivedAt) > dedupWindow }
        val content = obs.packet.contentKey
        if (history.any { it.content == content }) return out.apply { add(S400Event.Duplicate(obs.frameCounter)) }
        if (history.any { it.counter == obs.frameCounter }) {
            return out.apply { add(S400Event.Conflict(S400Event.Conflict.Reason.COUNTER_REUSED, obs.frameCounter)) }
        }
        history.addLast(Seen(obs.frameCounter, content, obs.receivedAt))

        val p = obs.packet
        when (p.kind) {
            S400PacketKind.MEASUREMENT -> {
                pending.remove(id)?.let { out += partial(it.obs) }
                if (p.impedanceTenthsOhm == null) out += S400Event.Weighing(weighing(obs, null, S400WeighingStatus.WEIGHT_ONLY))
                else pending[id] = Pending(obs)
            }
            S400PacketKind.HIGH_FREQUENCY_IMPEDANCE -> {
                val first = pending[id]?.obs
                when {
                    first == null -> out += S400Event.Unpaired(obs.frameCounter)
                    first.packet.profile != p.profile ->
                        out += S400Event.Conflict(S400Event.Conflict.Reason.PROFILE_MISMATCH, obs.frameCounter)
                    !deviceTimesCompatible(first.packet, p) -> {
                        pending.remove(id)
                        out += partial(first)
                        out += S400Event.Conflict(S400Event.Conflict.Reason.DEVICE_TIME_MISMATCH, obs.frameCounter)
                    }
                    else -> {
                        pending.remove(id)
                        out += S400Event.Weighing(weighing(first, p.impedanceTenthsOhm, S400WeighingStatus.COMPLETE))
                    }
                }
            }
        }
        return out
    }

    /** La persona se ha bajado de la báscula [deviceRef]/[productId]: cierra su pesada pendiente como parcial. */
    fun steppedOff(deviceRef: String, productId: Int): List<S400Event> =
        listOfNotNull(pending.remove(DeviceId(deviceRef, productId))?.let { partial(it.obs) })

    /** Cierra como parciales las pesadas pendientes caducadas en [now], o todas si [now] es null. */
    fun flush(now: Instant? = null): List<S400Event> {
        val out = ArrayList<S400Event>()
        if (now == null) {
            pending.values.forEach { out += partial(it.obs) }
            pending.clear()
        } else {
            expire(now, out)
        }
        return out
    }

    private fun expire(now: Instant, out: MutableList<S400Event>) {
        val gone = pending.filterValues { Duration.between(it.obs.receivedAt, now) > pairWindow }
        gone.forEach { (k, v) -> pending.remove(k); out += partial(v.obs) }
    }

    private fun deviceTimesCompatible(a: S400Packet, b: S400Packet): Boolean {
        val ta = a.deviceEpochSeconds ?: return true
        val tb = b.deviceEpochSeconds ?: return true
        return tb >= ta && tb - ta <= pairWindow.seconds
    }

    private fun partial(first: S400Observation) = S400Event.Weighing(weighing(first, null, S400WeighingStatus.PARTIAL))

    private fun weighing(first: S400Observation, z250: Int?, status: S400WeighingStatus): S400Weighing {
        val p = first.packet
        return S400Weighing(
            deviceRef = first.deviceRef,
            productId = first.productId,
            profile = p.profile,
            weightTenthsKg = requireNotNull(p.weightTenthsKg),
            heartRateBpm = p.heartRateBpm,
            impedance50kTenthsOhm = p.impedanceTenthsOhm,
            impedance250kTenthsOhm = z250,
            deviceEpochSeconds = p.deviceEpochSeconds,
            receivedAt = first.receivedAt,
            status = status,
        )
    }
}
