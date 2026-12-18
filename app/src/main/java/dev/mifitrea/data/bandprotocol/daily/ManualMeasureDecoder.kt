package dev.mifitrea.data.bandprotocol.daily

import dev.mifitrea.data.bandprotocol.fitness.DailyDataType
import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId

/*
 * Medidas manuales (`ManualMeasureParser`, dailyType 6). BAND10-PROTOCOLO.md §4.
 * Confirmado: registros mientras queden al menos 5 bytes, `ts u32 LE · tipo u8 · valor`. En v1 la longitud
 * del valor sale de una tabla; en v2+ el nibble alto del byte de tipo es la longitud y el bajo, el tipo.
 * Tipo 4 = temperatura, 5 = tensión arterial. Los tipos 1–3 son hipótesis ([DailyHypotheses.MANUAL_TYPE_GUESSES]).
 */

enum class ManualMeasureKind {
    TEMPERATURE,
    BLOOD_PRESSURE,
    /** Hipótesis sin verificar. */
    HEART_RATE_GUESS,
    /** Hipótesis sin verificar. */
    SPO2_GUESS,
    /** Hipótesis sin verificar. */
    STRESS_GUESS,
}

class ManualMeasurement(val time: Long, val type: Int, value: ByteArray) {
    private val data = value.copyOf()
    fun value(): ByteArray = data.copyOf()
    val valueLength: Int get() = data.size

    val kind: ManualMeasureKind?
        get() = when (type) {
            4 -> ManualMeasureKind.TEMPERATURE
            5 -> ManualMeasureKind.BLOOD_PRESSURE
            else -> DailyHypotheses.MANUAL_TYPE_GUESSES[type]
        }

    /** Entero sin signo LE si el valor mide 1 a 4 bytes; null en otro caso. Unidad sin verificar. */
    val unsignedValue: Long? get() = if (data.size in 1..4) data.uLe(0, data.size) else null

    override fun equals(other: Any?) = other is ManualMeasurement && time == other.time && type == other.type && data.contentEquals(other.data)
    override fun hashCode() = (time.hashCode() * 31 + type) * 31 + data.contentHashCode()
    override fun toString() = "ManualMeasurement(time=$time, type=$type, ${data.size} B)"
}

data class ManualMeasures(
    val id: FitnessFileId,
    val measurements: List<ManualMeasurement>,
    /** La lectura se detuvo antes del final (tipo v1 desconocido o valor truncado). */
    val stoppedEarly: Boolean,
)

object ManualMeasureDecoder {
    const val MIN_RECORD = 5
    private val V1_LENGTHS = mapOf(1 to 1, 2 to 1, 3 to 1, 4 to 4, 5 to 6)

    fun decode(id: FitnessFileId, body: ByteArray): DailyDecode<ManualMeasures> {
        if (id.isSport || id.dailyType != DailyDataType.MANUAL_MEASURE) return DailyDecode.Error(DailyDecodeError.WRONG_FILE_KIND)
        val version = id.version
        if (version < 1) return DailyDecode.Error(DailyDecodeError.UNSUPPORTED_VERSION)
        val data = DailyBody.split(body, DailyHypotheses.MANUAL_MEASURE_VALIDITY_LENGTH)?.data
            ?: return DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER)
        val out = ArrayList<ManualMeasurement>()
        var pos = 0
        var stopped = false
        while (data.size - pos >= MIN_RECORD) {
            val time = data.u32le(pos)
            val typeByte = data[pos + 4].toInt() and 0xFF
            val (type, length) = if (version == 1) {
                typeByte to V1_LENGTHS[typeByte]
            } else {
                (typeByte and 0x0F) to (typeByte ushr 4)
            }
            if (length == null || data.size - pos - MIN_RECORD < length) {
                stopped = true
                break
            }
            out += ManualMeasurement(time, type, data.copyOfRange(pos + MIN_RECORD, pos + MIN_RECORD + length))
            pos += MIN_RECORD + length
        }
        if (!stopped && pos != data.size) stopped = true
        return DailyDecode.Ok(ManualMeasures(id, out, stopped))
    }
}
