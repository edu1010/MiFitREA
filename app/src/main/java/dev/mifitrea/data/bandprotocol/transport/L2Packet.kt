package dev.mifitrea.data.bandprotocol.transport

/*
 * Paquete L2: 2 bytes `canal u8 · opcode u8` y la carga. Un L2 por cada trama L1 DATA
 * (BAND10-PROTOCOLO.md §1). Los códigos desconocidos se conservan como enteros.
 */

enum class L2Channel(val code: Int) {
    PB(1),
    MASS(2),
    MASS_VOICE(3),
    FILE_SENSOR(4),
    FILE_FITNESS(5),
    OTA(6),
    NETWORK(7),
    LYRA(8),
    RESEARCH(9),
    MULTI_MODAL(10);

    companion object {
        fun fromCode(code: Int): L2Channel? = entries.firstOrNull { it.code == code }
    }
}

enum class L2OpCode(val code: Int) {
    WRITE(1),
    /** Carga cifrada con la clave de sesión. */
    WRITE_ENC(2),
    READ(3);

    companion object {
        fun fromCode(code: Int): L2OpCode? = entries.firstOrNull { it.code == code }
    }
}

class L2Packet(val channelCode: Int, val opCodeCode: Int, payload: ByteArray = ByteArray(0)) {
    private val data = payload.copyOf()

    constructor(channel: L2Channel, opCode: L2OpCode, payload: ByteArray = ByteArray(0)) :
        this(channel.code, opCode.code, payload)

    init {
        require(channelCode in 0..0xFF && opCodeCode in 0..0xFF)
    }

    val channel: L2Channel? get() = L2Channel.fromCode(channelCode)
    val opCode: L2OpCode? get() = L2OpCode.fromCode(opCodeCode)
    val isEncrypted: Boolean get() = opCodeCode == L2OpCode.WRITE_ENC.code

    fun payload(): ByteArray = data.copyOf()

    fun encode(): ByteArray = byteArrayOf(channelCode.toByte(), opCodeCode.toByte()) + data

    /** La referencia exige `carga + 2 ≤ MPS remoto`; L1 no fragmenta. */
    fun fitsIn(remoteMps: Int): Boolean = data.size + HEADER_LENGTH <= remoteMps

    fun toFrame(sequence: Int): SppFrame = SppFrame(SppFrameType.DATA, sequence, encode())

    override fun equals(other: Any?) =
        other is L2Packet && channelCode == other.channelCode && opCodeCode == other.opCodeCode && data.contentEquals(other.data)

    override fun hashCode() = (channelCode * 31 + opCodeCode) * 31 + data.contentHashCode()
    override fun toString() = "L2Packet(channel=$channelCode, op=$opCodeCode, ${data.size} B)"

    companion object {
        const val HEADER_LENGTH = 2

        fun decode(bytes: ByteArray): L2Packet? {
            if (bytes.size < HEADER_LENGTH) return null
            return L2Packet(bytes[0].toInt() and 0xFF, bytes[1].toInt() and 0xFF, bytes.copyOfRange(HEADER_LENGTH, bytes.size))
        }

        /** Solo tramas DATA llevan L2. */
        fun fromFrame(frame: SppFrame): L2Packet? = if (frame.type == SppFrameType.DATA) decode(frame.payload()) else null
    }
}
