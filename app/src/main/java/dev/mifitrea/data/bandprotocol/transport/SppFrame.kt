package dev.mifitrea.data.bandprotocol.transport

/*
 * Trama L1 del transporte SPP de Mi Fitness 3.60.0i (pila «V2»), según el análisis estático de
 * ignore/investigacion/BAND10-PROTOCOLO.md §1. Lógica pura: no abre sockets ni envía nada.
 *
 * Cabecera de 8 bytes little-endian: magic A5 A5 · (frx << 4) | tipo · secuencia u8 · longitud u16 ·
 * CRC-16/ARC u16 de la carga. Después, la carga.
 * Pendiente (hipótesis): que la Band 10 use esta pila V2 y no la V1.
 */

/** Tipos L1 confirmados en la APK de referencia. */
enum class SppFrameType(val code: Int) {
    NAK(0),
    ACK(1),
    CMD(2),
    DATA(3);

    companion object {
        fun fromCode(code: Int): SppFrameType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Una trama L1. [frx] es el nibble alto del byte de tipo (la referencia usa `HEADER_FRX = 1` para tramas
 * que no exigen ACK). [sequence] es 0..255. La carga se copia al construir y al leer.
 */
class SppFrame(
    val type: SppFrameType,
    val sequence: Int,
    payload: ByteArray = ByteArray(0),
    val frx: Int = 0,
) {
    private val data = payload.copyOf()

    init {
        require(sequence in 0..0xFF) { "secuencia fuera de rango" }
        require(frx in 0..0x0F) { "frx fuera de rango" }
        require(data.size <= SppFrameCodec.MAX_PAYLOAD) { "carga demasiado larga" }
    }

    fun payload(): ByteArray = data.copyOf()
    val payloadSize: Int get() = data.size

    override fun equals(other: Any?): Boolean =
        other is SppFrame && type == other.type && sequence == other.sequence && frx == other.frx && data.contentEquals(other.data)

    override fun hashCode(): Int = ((type.hashCode() * 31 + sequence) * 31 + frx) * 31 + data.contentHashCode()

    override fun toString() = "SppFrame($type, seq=$sequence, frx=$frx, ${data.size} B)"
}

/** Resultado de decodificar una trama completa. */
sealed interface SppDecode {
    data class Ok(val frame: SppFrame) : SppDecode
    data class Error(val reason: SppFrameError) : SppDecode
}

enum class SppFrameError { TOO_SHORT, BAD_MAGIC, UNKNOWN_TYPE, LENGTH_MISMATCH, CRC_MISMATCH }

object SppFrameCodec {
    const val MAGIC_BYTE = 0xA5
    const val HEADER_LENGTH = 8
    const val MAX_PAYLOAD = 0xFFFF

    fun encode(frame: SppFrame): ByteArray {
        val payload = frame.payload()
        val out = ByteArray(HEADER_LENGTH + payload.size)
        out[0] = MAGIC_BYTE.toByte()
        out[1] = MAGIC_BYTE.toByte()
        out[2] = ((frame.frx shl 4) or frame.type.code).toByte()
        out[3] = frame.sequence.toByte()
        putU16(out, 4, payload.size)
        putU16(out, 6, Crc16Arc.compute(payload))
        payload.copyInto(out, HEADER_LENGTH)
        return out
    }

    /** Decodifica exactamente una trama, sin bytes sobrantes. */
    fun decode(bytes: ByteArray): SppDecode {
        if (bytes.size < HEADER_LENGTH) return SppDecode.Error(SppFrameError.TOO_SHORT)
        if (!hasMagic(bytes, 0)) return SppDecode.Error(SppFrameError.BAD_MAGIC)
        val length = u16(bytes, 4)
        if (bytes.size != HEADER_LENGTH + length) return SppDecode.Error(SppFrameError.LENGTH_MISMATCH)
        return decodeAt(bytes, 0, length)
    }

    internal fun hasMagic(bytes: ByteArray, at: Int): Boolean =
        (bytes[at].toInt() and 0xFF) == MAGIC_BYTE && (bytes[at + 1].toInt() and 0xFF) == MAGIC_BYTE

    /** Supone magic verificado y [length] bytes de carga disponibles desde `at + 8`. */
    internal fun decodeAt(bytes: ByteArray, at: Int, length: Int): SppDecode {
        val flags = bytes[at + 2].toInt() and 0xFF
        val type = SppFrameType.fromCode(flags and 0x0F) ?: return SppDecode.Error(SppFrameError.UNKNOWN_TYPE)
        val payload = bytes.copyOfRange(at + HEADER_LENGTH, at + HEADER_LENGTH + length)
        if (Crc16Arc.compute(payload) != u16(bytes, at + 6)) return SppDecode.Error(SppFrameError.CRC_MISMATCH)
        return SppDecode.Ok(SppFrame(type, bytes[at + 3].toInt() and 0xFF, payload, flags ushr 4))
    }

    internal fun u16(bytes: ByteArray, at: Int): Int = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    internal fun putU16(out: ByteArray, at: Int, value: Int) {
        out[at] = value.toByte()
        out[at + 1] = (value ushr 8).toByte()
    }
}

/**
 * CRC-16/ARC: reflejado, polinomio 0x8005 (0xA001 reflejado), inicial 0, sin XOR final.
 * Valor de control para "123456789": 0xBB3D. La referencia lo calcula solo sobre la carga.
 */
object Crc16Arc {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xA001 else c ushr 1 }
        c
    }

    fun compute(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Int {
        var crc = 0
        for (i in from until to) crc = (crc ushr 8) xor table[(crc xor bytes[i].toInt()) and 0xFF]
        return crc and 0xFFFF
    }
}
