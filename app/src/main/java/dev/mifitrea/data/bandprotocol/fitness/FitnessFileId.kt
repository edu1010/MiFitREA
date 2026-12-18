package dev.mifitrea.data.bandprotocol.fitness

import dev.mifitrea.data.sportrecord.SportRecordId

/*
 * Identificador de 7 bytes de un fichero de actividad (`FitnessDataId`), de cualquier familia.
 * SportRecordId solo acepta registros deportivos; este tipo cubre también los diarios y delega en él.
 *
 * 0–3 marca temporal u32 LE · 4 huso en cuartos de hora (con signo) · 5 versión (con signo) ·
 * 6 bit 7 familia (1 deporte, 0 diaria), bits 6–2 tipo de datos, bits 1–0 subtipo de fichero.
 * Hipótesis sin verificar: que la marca temporal sea un instante Unix en segundos UTC
 * (ver DailyHypotheses.TIMESTAMP_IS_UNIX_UTC).
 */
class FitnessFileId private constructor(private val raw: ByteArray) {
    val timestamp: Long get() = (0..3).fold(0L) { acc, i -> acc or ((raw[i].toLong() and 0xFF) shl (8 * i)) }
    val timezoneQuarterHours: Int get() = raw[4].toInt()
    val version: Int get() = raw[5].toInt()
    private val category: Int get() = raw[6].toInt() and 0xFF
    val isSport: Boolean get() = category and 0x80 != 0
    /** `dailyType` o `sportType` según la familia. */
    val dataType: Int get() = (category ushr 2) and 0x1F
    val fileType: Int get() = category and 0x03

    /** Tipo diario conocido, o null para deporte o códigos sin asignación. */
    val dailyType: DailyDataType? get() = if (isSport) null else DailyDataType.fromCode(dataType)

    fun bytes(): ByteArray = raw.copyOf()

    /** Clave estable para deduplicar: los 7 bytes en hexadecimal. */
    val key: String get() = raw.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun sportRecordId(): SportRecordId? = SportRecordId.decode(raw)

    override fun equals(other: Any?) = other is FitnessFileId && raw.contentEquals(other.raw)
    override fun hashCode() = raw.contentHashCode()
    override fun toString() = "FitnessFileId($key)"

    companion object {
        const val LENGTH = 7

        fun decode(bytes: ByteArray): FitnessFileId? = if (bytes.size == LENGTH) FitnessFileId(bytes.copyOf()) else null

        fun of(timestamp: Long, timezoneQuarterHours: Int, version: Int, sport: Boolean, dataType: Int, fileType: Int): FitnessFileId {
            require(timestamp in 0..0xFFFF_FFFFL && timezoneQuarterHours in -128..127 && version in -128..127)
            require(dataType in 0..0x1F && fileType in 0..3)
            val category = (if (sport) 0x80 else 0) or (dataType shl 2) or fileType
            return FitnessFileId(
                byteArrayOf(
                    timestamp.toByte(), (timestamp ushr 8).toByte(), (timestamp ushr 16).toByte(), (timestamp ushr 24).toByte(),
                    timezoneQuarterHours.toByte(), version.toByte(), category.toByte(),
                ),
            )
        }

        /** Ids concatenados de 7 bytes, como en la respuesta a «ids de hoy / históricos». Null si sobra algún byte. */
        fun splitConcatenated(bytes: ByteArray): List<FitnessFileId>? {
            if (bytes.size % LENGTH != 0) return null
            return (0 until bytes.size / LENGTH).map { FitnessFileId(bytes.copyOfRange(it * LENGTH, (it + 1) * LENGTH)) }
        }
    }
}

/** Selector diario `getDailyDataParserInstance` (BAND10-PROTOCOLO.md §4). */
enum class DailyDataType(val code: Int) {
    /** fileType 0 = registro por minuto, 1 = informe del día. */
    ACTIVITY(0),
    DAYTIME_SLEEP(2),
    NIGHT_SLEEP(3),
    USER_PROFILE(5),
    MANUAL_MEASURE(6),
    ALL_DAY_SLEEP(8),
    ABNORMAL(9),
    WEIGHT(10),
    ECG(11),
    TEMPERATURE(12);

    companion object {
        fun fromCode(code: Int): DailyDataType? = entries.firstOrNull { it.code == code }
    }
}
