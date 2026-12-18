package dev.mifitrea.data.scaleprotocol

import java.time.Duration
import java.time.Instant

/*
 * Objeto MiBeacon 0x6E16 de la Xiaomi Body Composition Scale S400, según fuentes públicas (ESPHome y xiaomi-ble).
 * No contrastado aún con una pesada de la unidad real (ver PublicFormatStatus).
 *
 * Datos, 9 bytes LE: perfil (u8) ‖ u32 empaquetado ‖ marca UNIX (u32).
 *   bits 0–10  peso × 10 (kg)
 *   bits 11–17 pulso − 50 (válido 1–126)
 *   bits 18–31 impedancia × 10 (Ω)
 * Cada pesada llega en dos paquetes: (a) peso, pulso e impedancia de 50 kHz; (b) sin peso ni pulso, con la
 * impedancia de 250 kHz. Con calcetines sólo llega peso. Todo a cero = la persona bajó de la báscula.
 */

const val S400_OBJECT_ID = 0x6E16

/** Valores ausentes quedan en null: nunca se sustituyen por 0. */
data class S400Packet(
    /** Ranura de usuario del aparato (1–5 según las fuentes). */
    val profile: Int,
    val weightKg: Double?,
    val heartRateBpm: Int?,
    /** Impedancia en Ω; de 50 kHz si llega junto al peso, de 250 kHz si llega sola. */
    val impedanceOhm: Double?,
    /** Reloj de la báscula; depende de que la app de Xiaomi lo haya ajustado. No usar como hora de la pesada. */
    val deviceTime: Instant?,
) {
    enum class Kind { WEIGHT, HIGH_FREQUENCY_IMPEDANCE, STEPPED_OFF, OTHER }

    val kind: Kind
        get() = when {
            weightKg != null -> Kind.WEIGHT
            impedanceOhm != null && heartRateBpm == null -> Kind.HIGH_FREQUENCY_IMPEDANCE
            heartRateBpm == null && impedanceOhm == null -> Kind.STEPPED_OFF
            else -> Kind.OTHER
        }
}

object S400AdvertisementDecoder {

    private const val NO_WEIGHT_PRO = 0x7FF

    /** Null si el objeto no es 0x6E16 o no mide 9 bytes. */
    fun decode(obj: MiBeaconObject): S400Packet? {
        if (obj.id != S400_OBJECT_ID || obj.size != 9) return null
        val d = obj.data
        val packed = u32le(d, 1)
        val time = u32le(d, 5)
        val weightRaw = (packed and 0x7FF).toInt()
        val heartRaw = ((packed ushr 11) and 0x7F).toInt()
        val impedanceRaw = ((packed ushr 18) and 0x3FFF).toInt()
        return S400Packet(
            profile = d[0].toInt() and 0xFF,
            weightKg = weightRaw.takeIf { it != 0 && it != NO_WEIGHT_PRO }?.let { it / 10.0 },
            heartRateBpm = heartRaw.takeIf { it in 1..126 }?.let { it + 50 },
            impedanceOhm = impedanceRaw.takeIf { it != 0 }?.let { it / 10.0 },
            deviceTime = time.takeIf { it != 0L }?.let { Instant.ofEpochSecond(it) },
        )
    }

    /** Primer objeto 0x6E16 decodificable de la lista, o null. */
    fun decode(objects: List<MiBeaconObject>): S400Packet? = objects.firstNotNullOfOrNull { decode(it) }

    private fun u32le(b: ByteArray, at: Int): Long =
        (0 until 4).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xFF) shl (8 * i)) }
}

/** Una pesada ya unida. [highImpedanceOhm] null = con calcetines, o el segundo paquete no llegó a tiempo. */
data class S400Weighing(
    val profile: Int,
    val weightKg: Double,
    val heartRateBpm: Int?,
    val lowImpedanceOhm: Double?,
    val highImpedanceOhm: Double?,
    val deviceTime: Instant?,
    /** Hora del receptor al recibir el primer paquete: referencia temporal fiable de la pesada. */
    val receivedAt: Instant,
    val frameCounters: List<Int>,
    val completion: Completion,
) {
    enum class Completion {
        /** Peso más las dos impedancias. */
        BOTH_IMPEDANCES,
        /** El primer paquete llegó sin impedancia: se toma como estable (pies con calcetines). */
        WEIGHT_ONLY,
        /** Había impedancia de 50 kHz pero no llegó la de 250 kHz antes del plazo o la persona bajó. */
        SECOND_PACKET_MISSING,
    }

    val hasBothImpedances: Boolean get() = lowImpedanceOhm != null && highImpedanceOhm != null
}

/**
 * Une los dos paquetes de cada pesada. No hace E/S: el llamador entrega cada anuncio descifrado con su contador
 * de trama y la hora de recepción, y llama a [poll] periódicamente para cerrar pesadas a medias.
 */
class S400MeasurementAssembler(
    private val secondPacketTimeout: Duration = Duration.ofSeconds(15),
    private val recentCounterWindow: Int = 16,
) {
    sealed interface Event {
        data class Completed(val weighing: S400Weighing) : Event
        /** Mismo contador que un anuncio ya aceptado: el aparato repite cada anuncio varias veces. */
        data object Duplicate : Event
        data object Waiting : Event
        data class Ignored(val reason: String) : Event
    }

    private class Pending(val packet: S400Packet, val counter: Int, val at: Instant)

    private var pending: Pending? = null
    private val recentCounters = ArrayDeque<Int>()

    /** Puede devolver dos pesadas si una pendiente caduca al llegar la siguiente. */
    fun accept(frameCounter: Int, packet: S400Packet, receivedAt: Instant): List<Event> {
        require(frameCounter in 0..255) { "contador de trama de 8 bits" }
        if (frameCounter in recentCounters) return listOf(Event.Duplicate)
        remember(frameCounter)

        val out = ArrayList<Event>()
        expire(receivedAt)?.let { out += it }

        when (packet.kind) {
            S400Packet.Kind.WEIGHT -> {
                pending?.let { out += finish(it, null, S400Weighing.Completion.SECOND_PACKET_MISSING) }
                pending = null
                if (packet.impedanceOhm == null) {
                    out += finish(Pending(packet, frameCounter, receivedAt), null, S400Weighing.Completion.WEIGHT_ONLY)
                } else {
                    pending = Pending(packet, frameCounter, receivedAt)
                    out += Event.Waiting
                }
            }
            S400Packet.Kind.HIGH_FREQUENCY_IMPEDANCE -> {
                val first = pending
                when {
                    first == null -> out += Event.Ignored("impedancia de 250 kHz sin paquete de peso previo")
                    first.packet.profile != packet.profile -> {
                        out += finish(first, null, S400Weighing.Completion.SECOND_PACKET_MISSING)
                        pending = null
                        out += Event.Ignored("segundo paquete de otro perfil")
                    }
                    else -> {
                        pending = null
                        out += finish(first, packet, S400Weighing.Completion.BOTH_IMPEDANCES, frameCounter)
                    }
                }
            }
            S400Packet.Kind.STEPPED_OFF -> {
                pending?.let { out += finish(it, null, S400Weighing.Completion.SECOND_PACKET_MISSING) }
                pending = null
                if (out.isEmpty()) out += Event.Ignored("báscula libre")
            }
            S400Packet.Kind.OTHER -> out += Event.Ignored("combinación de campos no descrita")
        }
        return out
    }

    /** Cierra la pesada pendiente si ha superado el plazo. */
    fun poll(now: Instant): List<Event> = listOfNotNull(expire(now))

    private fun expire(now: Instant): Event? {
        val p = pending ?: return null
        if (Duration.between(p.at, now) < secondPacketTimeout) return null
        pending = null
        return finish(p, null, S400Weighing.Completion.SECOND_PACKET_MISSING)
    }

    private fun remember(counter: Int) {
        recentCounters.addLast(counter)
        while (recentCounters.size > recentCounterWindow) recentCounters.removeFirst()
    }

    private fun finish(first: Pending, second: S400Packet?, completion: S400Weighing.Completion, secondCounter: Int? = null) =
        Event.Completed(
            S400Weighing(
                profile = first.packet.profile,
                weightKg = requireNotNull(first.packet.weightKg),
                heartRateBpm = first.packet.heartRateBpm,
                lowImpedanceOhm = first.packet.impedanceOhm,
                highImpedanceOhm = second?.impedanceOhm,
                deviceTime = first.packet.deviceTime,
                receivedAt = first.at,
                frameCounters = listOfNotNull(first.counter, secondCounter),
                completion = completion,
            ),
        )
}
