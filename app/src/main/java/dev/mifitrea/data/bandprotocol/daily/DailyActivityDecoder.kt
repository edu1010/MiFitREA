package dev.mifitrea.data.bandprotocol.daily

import dev.mifitrea.data.bandprotocol.fitness.DailyDataType
import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId

/*
 * Actividad diaria por minuto (`DailyRecordParser`, dailyType 0, fileType 0). BAND10-PROTOCOLO.md §4.
 * Confirmado: muestras de un minuto, máximo 1440, la primera en la marca del identificador redondeada hacia
 * abajo al minuto; descriptores de grupos por versión. Las unidades no están verificadas: los valores son
 * brutos. Un campo ausente o inválido es null, nunca 0.
 */

enum class DailyField {
    /** v1, tipo 0: destino desconocido. */
    RAW_T0,
    ABNORMAL_HR,
    STEPS,
    ACTIVITY_TYPE,
    CALORIES,
    ACTIVITY_HI_LEVEL,
    SPORT_TYPE,
    DISTANCE,
    HEART_RATE,
    ENERGY,
    /** v1, tipo 10: destino desconocido. */
    RAW_T10,
    TOTAL_CALORIES,
    ENERGY_STATE,
    ENERGY_STATE_VALUE,
    HR_PRE_ABNORMAL,
    SPO2,
    STRESS,
    LIGHT_VALUE,
    BODY_MOMENTUM,
}

/** Una muestra de un minuto. Valores brutos, sin unidades verificadas. */
data class MinuteSample(
    /** Inicio del minuto en la escala de la marca del identificador (ver DailyHypotheses.TIMESTAMP_IS_UNIX_UTC). */
    val startSecond: Long,
    val steps: Int? = null,
    val calories: Int? = null,
    val activityType: Int? = null,
    val sportType: Int? = null,
    val activityHiLevel: Int? = null,
    val distance: Int? = null,
    val heartRate: Int? = null,
    val energy: Int? = null,
    val totalCalories: Int? = null,
    val energyState: Int? = null,
    /** Con signo: bit 7 = signo y bits 0–6 = módulo en v2+; bruto en v1. */
    val energyStateValue: Int? = null,
    val abnormalHr: Boolean? = null,
    val hrPreAbnormal: Int? = null,
    val spo2: Int? = null,
    val stress: Int? = null,
    val lightValue: Int? = null,
    val bodyMomentum: Int? = null,
)

data class DailyActivity(
    val id: FitnessFileId,
    val samples: List<MinuteSample>,
    /** Quedaban bytes que no completan una muestra. */
    val truncatedTail: Boolean,
    /** Había más de 1440 muestras y se ignoraron las sobrantes. */
    val overflow: Boolean,
)

enum class DailyDecodeError { WRONG_FILE_KIND, UNSUPPORTED_VERSION, TRUNCATED_HEADER, EMPTY_RECORD }

sealed interface DailyDecode<out T> {
    data class Ok<T>(val value: T) : DailyDecode<T>
    data class Error(val reason: DailyDecodeError) : DailyDecode<Nothing>
}

object DailyActivityDecoder {
    const val MAX_SAMPLES = 1440
    val SUPPORTED_VERSIONS = 1..4

    private fun f(key: DailyField, offset: Int, bits: Int, minVersion: Int = 0) = FieldSpec(key, offset, bits, minVersion)
    private fun g(width: Int, vararg fields: FieldSpec<DailyField>, minVersion: Int = 0) = GroupSpec(width, fields.toList(), minVersion)

    private val LAYOUT_V1 = listOf(
        g(2, f(DailyField.RAW_T0, 15, 1), f(DailyField.ABNORMAL_HR, 14, 1), f(DailyField.STEPS, 0, 14)),
        g(1, f(DailyField.ACTIVITY_TYPE, 4, 4), f(DailyField.CALORIES, 0, 4)),
        g(1, f(DailyField.ACTIVITY_HI_LEVEL, 5, 3, minVersion = 3), f(DailyField.SPORT_TYPE, 0, 5)),
        g(2, f(DailyField.DISTANCE, 0, 16)),
        g(1, f(DailyField.HEART_RATE, 0, 8)),
        g(1, f(DailyField.ENERGY, 0, 8)),
        g(2, f(DailyField.RAW_T10, 13, 3), f(DailyField.ENERGY_STATE, 11, 2), f(DailyField.ENERGY_STATE_VALUE, 0, 11)),
        g(1, f(DailyField.HR_PRE_ABNORMAL, 0, 8)),
    )

    private val LAYOUT_V2_PLUS = listOf(
        g(2, f(DailyField.ABNORMAL_HR, 14, 1), f(DailyField.STEPS, 0, 14)),
        g(1, f(DailyField.ACTIVITY_TYPE, 6, 2), f(DailyField.CALORIES, 0, 6)),
        g(1, f(DailyField.ACTIVITY_HI_LEVEL, 5, 3, minVersion = 3), f(DailyField.SPORT_TYPE, 0, 5)),
        g(2, f(DailyField.DISTANCE, 0, 16)),
        g(1, f(DailyField.HEART_RATE, 0, 8)),
        g(1, f(DailyField.ENERGY, 0, 8)),
        g(2, f(DailyField.TOTAL_CALORIES, 10, 6), f(DailyField.ENERGY_STATE, 8, 2), f(DailyField.ENERGY_STATE_VALUE, 0, 8)),
        g(1, f(DailyField.SPO2, 0, 8), minVersion = 3),
        g(1, f(DailyField.STRESS, 0, 8), minVersion = 3),
        // Grupo 10: byte consumido sin destino. Validez dinámica no reproducida (hipótesis: nibble normal).
        g(1, minVersion = 2),
        g(2, f(DailyField.LIGHT_VALUE, 0, 16), minVersion = 4),
        g(2, f(DailyField.BODY_MOMENTUM, 0, 16), minVersion = 4),
    )

    fun layout(version: Int): List<GroupSpec<DailyField>> = if (version <= 1) LAYOUT_V1 else LAYOUT_V2_PLUS

    /** Bytes de validez esperados para [version] (hipótesis, ver [DailyHypotheses.activityValidityLength]). */
    fun validityLength(version: Int): Int =
        DailyHypotheses.activityValidityLength(GroupedRecordReader.groupCount(layout(version), version))

    fun decode(id: FitnessFileId, body: ByteArray): DailyDecode<DailyActivity> {
        if (id.isSport || id.dailyType != DailyDataType.ACTIVITY || id.fileType != 0) return DailyDecode.Error(DailyDecodeError.WRONG_FILE_KIND)
        val version = id.version
        if (version !in SUPPORTED_VERSIONS) return DailyDecode.Error(DailyDecodeError.UNSUPPORTED_VERSION)
        val parts = DailyBody.split(body, validityLength(version)) ?: return DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER)
        val reader = GroupedRecordReader.create(layout(version), parts.validity, version)
            ?: return DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER)
        val width = reader.recordWidth
        if (width == 0) {
            return if (parts.data.isEmpty()) DailyDecode.Ok(DailyActivity(id, emptyList(), truncatedTail = false, overflow = false))
            else DailyDecode.Error(DailyDecodeError.EMPTY_RECORD)
        }
        val available = parts.data.size / width
        val count = minOf(available, MAX_SAMPLES)
        val first = id.timestamp - id.timestamp % 60
        val samples = (0 until count).map { i -> toSample(first + 60L * i, reader.read(parts.data, i * width), version) }
        return DailyDecode.Ok(
            DailyActivity(id, samples, truncatedTail = parts.data.size % width != 0, overflow = available > MAX_SAMPLES),
        )
    }

    private fun toSample(start: Long, v: Map<DailyField, Long>, version: Int): MinuteSample {
        fun i(k: DailyField) = v[k]?.toInt()
        val energyValue = v[DailyField.ENERGY_STATE_VALUE]?.let { raw ->
            if (version >= 2) {
                val magnitude = (raw and 0x7F).toInt()
                if (raw and 0x80 != 0L) -magnitude else magnitude
            } else raw.toInt()
        }
        return MinuteSample(
            startSecond = start,
            steps = i(DailyField.STEPS),
            calories = i(DailyField.CALORIES),
            activityType = i(DailyField.ACTIVITY_TYPE),
            sportType = i(DailyField.SPORT_TYPE),
            activityHiLevel = i(DailyField.ACTIVITY_HI_LEVEL),
            distance = i(DailyField.DISTANCE),
            heartRate = i(DailyField.HEART_RATE),
            energy = i(DailyField.ENERGY),
            totalCalories = i(DailyField.TOTAL_CALORIES),
            energyState = i(DailyField.ENERGY_STATE),
            energyStateValue = energyValue,
            abnormalHr = v[DailyField.ABNORMAL_HR]?.let { it > 0 },
            hrPreAbnormal = i(DailyField.HR_PRE_ABNORMAL),
            spo2 = i(DailyField.SPO2),
            stress = i(DailyField.STRESS),
            lightValue = i(DailyField.LIGHT_VALUE),
            bodyMomentum = i(DailyField.BODY_MOMENTUM),
        )
    }
}
