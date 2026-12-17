package dev.mifitrea.data.sportrecord

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Header of a reassembled outdoor sport record for the verified versions. */
data class OutdoorSportBlockHeader(
    val bodyOffset: Int,
    val validityBytes: List<Int>,
) {
    companion object {
        private const val SERVER_ID_SIZE = 7
        private const val SKIPPED_HEADER_SIZE = 1
        private const val VALIDITY_SIZE = 2
        private const val VALIDITY_OFFSET = SERVER_ID_SIZE + SKIPPED_HEADER_SIZE
        private const val HEADER_SIZE = VALIDITY_OFFSET + VALIDITY_SIZE
        private val supportedSportTypes = setOf(1, 2, 4, 5, 15)

        /** The identifier comes from the receiver. Only the header is validated. */
        fun decode(block: ByteArray, recordId: SportRecordId): OutdoorSportBlockHeader? {
            if (block.size < HEADER_SIZE || recordId.version !in 1..2 ||
                recordId.sportTypeCode !in supportedSportTypes
            ) {
                return null
            }

            val prefix = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            val timestamp = prefix.int.toLong() and 0xffff_ffffL
            val timezone = prefix.get().toInt()
            val version = prefix.get().toInt()
            val sportType = prefix.get().toInt() and 0xff
            if (timestamp != recordId.timestamp || timezone != recordId.timezoneQuarterHours ||
                version != recordId.version || sportType != recordId.sportTypeCode
            ) {
                return null
            }

            return OutdoorSportBlockHeader(
                bodyOffset = HEADER_SIZE,
                validityBytes = listOf(
                    block[VALIDITY_OFFSET].toInt() and 0xff,
                    block[VALIDITY_OFFSET + 1].toInt() and 0xff,
                ),
            )
        }
    }
}
