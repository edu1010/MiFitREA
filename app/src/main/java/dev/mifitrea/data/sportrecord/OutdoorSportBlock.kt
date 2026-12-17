package dev.mifitrea.data.sportrecord

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A reassembled record at the receiver boundary, before decoding individual samples.
 * The device ID and the server prefix encode the sport differently. Neither input
 * is a raw Bluetooth frame. A nonempty body does not establish a complete workout.
 */
class OutdoorSportBlock private constructor(
    val id: SportRecordId,
    val header: OutdoorSportBlockHeader,
    private val payload: ByteArray,
) {
    /** Independent cursors cannot consume the header or mutate the received data. */
    fun body(): ByteBuffer = ByteBuffer.wrap(payload).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)

    companion object {
        fun decode(deviceId: ByteArray, reassembled: ByteArray): OutdoorSportBlock? {
            val id = SportRecordId.decode(deviceId) ?: return null
            val header = OutdoorSportBlockHeader.decode(reassembled, id) ?: return null
            if (header.bodyOffset >= reassembled.size) return null
            return OutdoorSportBlock(id, header, reassembled.copyOfRange(header.bodyOffset, reassembled.size))
        }
    }
}
