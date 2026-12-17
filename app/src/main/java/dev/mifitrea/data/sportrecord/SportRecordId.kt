package dev.mifitrea.data.sportrecord

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Metadata carried by the identifier of an already received sports record. */
data class SportRecordId(
    val timestamp: Long,
    val timezoneQuarterHours: Int,
    val version: Int,
    val sportTypeCode: Int,
) {
    companion object {
        private const val IDENTIFIER_SIZE = 7
        private const val CATEGORY_OFFSET = 6
        private const val SPORT_FAMILY_MASK = 0x80
        private const val SPORT_TYPE_MASK = 0x1f
        private const val FILE_TYPE_MASK = 0x03
        private const val RECORD_FILE_TYPE = 0

        /** Takes the isolated identifier. Returns null for a different length, family or file type. */
        fun decode(identifier: ByteArray): SportRecordId? {
            if (identifier.size != IDENTIFIER_SIZE) return null

            val category = identifier[CATEGORY_OFFSET].toInt() and 0xff
            val isSport = (category and SPORT_FAMILY_MASK) != 0
            val fileType = category and FILE_TYPE_MASK
            if (!isSport || fileType != RECORD_FILE_TYPE) return null

            val buffer = ByteBuffer.wrap(identifier).order(ByteOrder.LITTLE_ENDIAN)
            return SportRecordId(
                timestamp = buffer.int.toLong() and 0xffff_ffffL,
                timezoneQuarterHours = buffer.get().toInt(),
                version = buffer.get().toInt(),
                sportTypeCode = (category ushr 2) and SPORT_TYPE_MASK,
            )
        }
    }
}
