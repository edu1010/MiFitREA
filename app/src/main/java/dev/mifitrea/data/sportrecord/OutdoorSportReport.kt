package dev.mifitrea.data.sportrecord

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Selected fields of an outdoor summary (file type 1), separate from the sample file.
 * Keep source units until checked against a device. In particular the two timestamps
 * are not assumed to be UTC, and neither duration is inferred from them.
 */
data class OutdoorSportReport(
    val sportTypeCode: Int,
    val version: Int,
    val timestamp: Long,
    val timezoneQuarterHours: Int,
    val startRaw: Long?,
    val endRaw: Long?,
    val durationRaw: Long?,
    val distanceRaw: Long?,
    val caloriesRaw: Int?,
    val steps: Long?,
    val averageHeartRate: Int?,
    val maximumHeartRate: Int?,
    val minimumHeartRate: Int?,
    val totalCaloriesRaw: Int?,
    val validDurationRaw: Long?,
) {
    companion object {
        private const val VALIDITY_OFFSET = 8
        private const val BODY_OFFSET = VALIDITY_OFFSET + 4
        private val outdoorCodes = setOf(1, 2, 4, 5)

        /** Takes the separate device identifier and the complete, reassembled report. */
        fun decode(deviceId: ByteArray, block: ByteArray): OutdoorSportReport? {
            if (deviceId.size != 7) return null
            val category = deviceId[6].toInt() and 0xff
            if (category and 0x83 != 0x81) return null
            val sport = (category ushr 2) and 31
            if (sport !in outdoorCodes) return null
            val version = deviceId[5].toInt()
            val length = when (version) {
                1 -> 87
                2 -> 89
                3 -> 97
                else -> return null // v4 changes the validity map and adds conditional data.
            }
            if (block.size != BODY_OFFSET + length) return null
            if ((0..5).any { deviceId[it] != block[it] } || block[6].toInt() != sport) return null
            val buf = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            // A cleared validity bit hides a field but its bytes still occupy their slot.
            fun valid(index: Int) = block[VALIDITY_OFFSET + index / 8].toInt() and (0x80 ushr (index % 8)) != 0
            fun u32(index: Int, offset: Int) =
                if (valid(index)) buf.getInt(BODY_OFFSET + offset).toLong() and 0xffff_ffffL else null
            fun u16(index: Int, offset: Int) =
                if (valid(index)) buf.getShort(BODY_OFFSET + offset).toInt() and 0xffff else null
            fun pulse(index: Int, offset: Int) =
                if (valid(index)) (buf.get(BODY_OFFSET + offset).toInt() and 0xff).takeIf { it > 0 } else null
            return OutdoorSportReport(
                sport, version, buf.getInt(0).toLong() and 0xffff_ffffL, block[4].toInt(),
                startRaw = u32(0, 0), endRaw = u32(1, 4), durationRaw = u32(2, 8),
                distanceRaw = u32(3, 12), caloriesRaw = u16(4, 16), steps = u32(8, 30),
                averageHeartRate = pulse(10, 36), maximumHeartRate = pulse(11, 37),
                minimumHeartRate = pulse(12, 38),
                totalCaloriesRaw = if (version >= 2) u16(27, 87) else null,
                validDurationRaw = if (version >= 3) u32(28, 89) else null,
            )
        }
    }
}
