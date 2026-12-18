package dev.mifitrea.data.bandprotocol.transport

/*
 * Carga de las tramas L1 de tipo CMD: primer byte = orden, después configuración TLV
 * `{tipo u8, longitud u16 LE, valor}`. SppVersion.matchesPhoneStart reconoce los valores de inicio
 * de la aplicación de referencia. Los parámetros negociados con el dispositivo pueden diferir.
 */

enum class L1CommandCode(val code: Int) {
    START_REQ(1),
    START_RSP(2),
    STOP_REQ(3),
    STOP_RSP(4);

    companion object {
        fun fromCode(code: Int): L1CommandCode? = entries.firstOrNull { it.code == code }
    }
}

/** Tipos TLV conocidos. Un tipo desconocido se conserva como [L1ConfigTlv] con [L1ConfigTlv.knownType] nulo. */
enum class L1ConfigType(val code: Int) {
    VERSION(1),
    MPS(2),
    TX_WIN(3),
    SEND_TIMEOUT(4),
    DEVICE_TYPE(5),
    DEVICE_NAME(6);

    companion object {
        fun fromCode(code: Int): L1ConfigType? = entries.firstOrNull { it.code == code }
    }
}

class L1ConfigTlv(val type: Int, value: ByteArray) {
    private val data = value.copyOf()

    init {
        require(type in 0..0xFF)
        require(data.size <= 0xFFFF)
    }

    val knownType: L1ConfigType? get() = L1ConfigType.fromCode(type)
    fun value(): ByteArray = data.copyOf()
    val size: Int get() = data.size

    /** Entero sin signo little-endian si el valor mide 1, 2 o 4 bytes; null en otro caso. */
    fun unsignedLe(): Long? = when (data.size) {
        1, 2, 4 -> data.foldIndexed(0L) { i, acc, b -> acc or ((b.toLong() and 0xFF) shl (8 * i)) }
        else -> null
    }

    override fun equals(other: Any?) = other is L1ConfigTlv && type == other.type && data.contentEquals(other.data)
    override fun hashCode() = type * 31 + data.contentHashCode()
    override fun toString() = "L1ConfigTlv(type=$type, ${data.size} B)"

    companion object {
        fun u16(type: L1ConfigType, value: Int): L1ConfigTlv {
            require(value in 0..0xFFFF)
            return L1ConfigTlv(type.code, byteArrayOf(value.toByte(), (value ushr 8).toByte()))
        }
    }
}

/** Orden L1 con su configuración. El código se conserva aunque sea desconocido. */
data class L1Command(val code: Int, val config: List<L1ConfigTlv> = emptyList()) {
    init {
        require(code in 0..0xFF)
    }

    val knownCode: L1CommandCode? get() = L1CommandCode.fromCode(code)

    fun find(type: L1ConfigType): L1ConfigTlv? = config.firstOrNull { it.type == type.code }

    /** Tamaño máximo de paquete que acepta el otro extremo, si lo comunica en 2 bytes. */
    val mps: Int? get() = find(L1ConfigType.MPS)?.takeIf { it.size == 2 }?.unsignedLe()?.toInt()
    val txWindow: Int? get() = find(L1ConfigType.TX_WIN)?.takeIf { it.size == 2 }?.unsignedLe()?.toInt()
    val sendTimeout: Int? get() = find(L1ConfigType.SEND_TIMEOUT)?.takeIf { it.size == 2 }?.unsignedLe()?.toInt()

    fun encode(): ByteArray {
        val out = ArrayList<Byte>()
        out += code.toByte()
        for (tlv in config) {
            out += tlv.type.toByte()
            out += tlv.size.toByte()
            out += (tlv.size ushr 8).toByte()
            tlv.value().forEach { out += it }
        }
        return out.toByteArray()
    }

    fun toFrame(sequence: Int): SppFrame = SppFrame(SppFrameType.CMD, sequence, encode())

    companion object {
        /** Null si la carga está vacía o un TLV se sale de ella. */
        fun decode(payload: ByteArray): L1Command? {
            if (payload.isEmpty()) return null
            val config = ArrayList<L1ConfigTlv>()
            var pos = 1
            while (pos < payload.size) {
                if (payload.size - pos < 3) return null
                val type = payload[pos].toInt() and 0xFF
                val length = SppFrameCodec.u16(payload, pos + 1)
                pos += 3
                if (payload.size - pos < length) return null
                config += L1ConfigTlv(type, payload.copyOfRange(pos, pos + length))
                pos += length
            }
            return L1Command(payload[0].toInt() and 0xFF, config)
        }
    }
}
