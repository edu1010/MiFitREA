package dev.mifitrea.data.sportrecord

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Reassembles fitness data segments that the official receiver gets after transport, following
 * FitnessDataReceiver of Mi Fitness 3.60.0i (static evidence in ignore/investigacion/BAND10-PROTOCOLO.md):
 *
 * - Each segment starts with two little-endian shorts: total segment count, then 1-based sequence.
 *   Everything after those four bytes is payload.
 * - Payloads are concatenated in sequence order. In the active mode (FitnessReceiverHandler builds
 *   the receiver with crc32Verify = true) the last four bytes are the standard CRC-32 (IEEE,
 *   reflected 0xEDB88320, as java.util.zip.CRC32) of everything before them, little-endian.
 * - The first seven bytes of the checked content are the device data identifier; the rest is the body.
 *
 * Stricter than the reference: every inconsistency is reported and discards the partial state,
 * and the total size is bounded. It does not read transport, does not request data and keeps no
 * device identity. Not thread-safe: one instance per data stream.
 */
class FitnessDataAssembler(
    private val crc32Verify: Boolean = true,
    private val maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
) {
    init {
        require(maxTotalBytes >= DATA_ID_LENGTH + CRC_LENGTH) { "maxTotalBytes too small" }
    }

    private val payloads = ArrayList<ByteArray>()
    private var expectedTotal = 0
    private var bytes = 0

    /** Feeds one segment as delivered to the receiver. The input array is copied, never kept. */
    fun accept(segment: ByteArray): FitnessAssemblyStep {
        if (segment.size < SEGMENT_HEADER_LENGTH) return reject(FitnessAssemblyError.SEGMENT_TOO_SHORT)
        val header = ByteBuffer.wrap(segment, 0, SEGMENT_HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        val total = header.short.toInt()
        val sequence = header.short.toInt()
        if (total < 1 || sequence < 1) return reject(FitnessAssemblyError.INVALID_COUNT)
        if (sequence > total) return reject(FitnessAssemblyError.SEQUENCE_ABOVE_TOTAL)

        var discarded = false
        if (payloads.isNotEmpty() && sequence == 1) {
            // A new stream starts: the reference also drops the unfinished one.
            discarded = true
            reset()
        }
        if (payloads.isEmpty()) {
            if (sequence != 1) return reject(FitnessAssemblyError.SEQUENCE_OUT_OF_ORDER)
            expectedTotal = total
        } else {
            if (total != expectedTotal) return reject(FitnessAssemblyError.TOTAL_CHANGED)
            if (sequence != payloads.size + 1) return reject(FitnessAssemblyError.SEQUENCE_OUT_OF_ORDER)
        }

        val payloadLength = segment.size - SEGMENT_HEADER_LENGTH
        if (payloadLength > maxTotalBytes - bytes) return reject(FitnessAssemblyError.TOO_LARGE)
        payloads += segment.copyOfRange(SEGMENT_HEADER_LENGTH, segment.size)
        bytes += payloadLength

        if (sequence < total) return FitnessAssemblyStep.Pending(received = sequence, total = total, discardedPartial = discarded)
        return merge().also { reset() }
    }

    /** Drops any unfinished stream. */
    fun reset() {
        payloads.clear()
        expectedTotal = 0
        bytes = 0
    }

    private fun merge(): FitnessAssemblyStep {
        val all = ByteArray(bytes)
        var offset = 0
        for (p in payloads) {
            p.copyInto(all, offset)
            offset += p.size
        }
        val contentLength = if (crc32Verify) bytes - CRC_LENGTH else bytes
        if (contentLength < DATA_ID_LENGTH) return FitnessAssemblyStep.Rejected(FitnessAssemblyError.TRUNCATED)
        if (crc32Verify) {
            val expected = ByteBuffer.wrap(all, contentLength, CRC_LENGTH).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffff_ffffL
            val actual = CRC32().apply { update(all, 0, contentLength) }.value
            if (expected != actual) return FitnessAssemblyStep.Rejected(FitnessAssemblyError.CRC_MISMATCH)
        }
        return FitnessAssemblyStep.Complete(
            AssembledFitnessData(
                deviceId = all.copyOfRange(0, DATA_ID_LENGTH),
                body = all.copyOfRange(DATA_ID_LENGTH, contentLength),
            ),
        )
    }

    private fun reject(error: FitnessAssemblyError): FitnessAssemblyStep {
        reset()
        return FitnessAssemblyStep.Rejected(error)
    }

    companion object {
        /** FitnessDataReceiver.DATA_ID_LENGTH, set to 7 in its constructor. */
        const val DATA_ID_LENGTH = 7
        const val SEGMENT_HEADER_LENGTH = 4
        const val CRC_LENGTH = 4
        const val DEFAULT_MAX_TOTAL_BYTES = 8 * 1024 * 1024
    }
}

enum class FitnessAssemblyError {
    SEGMENT_TOO_SHORT,
    /** Total or sequence not positive as signed little-endian shorts. */
    INVALID_COUNT,
    SEQUENCE_ABOVE_TOTAL,
    /** Missing first segment, gap or repetition. */
    SEQUENCE_OUT_OF_ORDER,
    TOTAL_CHANGED,
    TOO_LARGE,
    /** Complete stream shorter than the CRC plus the identifier. */
    TRUNCATED,
    CRC_MISMATCH,
}

sealed interface FitnessAssemblyStep {
    /** [discardedPartial] marks that an unfinished stream was dropped because a new one started. */
    data class Pending(val received: Int, val total: Int, val discardedPartial: Boolean = false) : FitnessAssemblyStep
    class Complete(val data: AssembledFitnessData) : FitnessAssemblyStep
    data class Rejected(val error: FitnessAssemblyError) : FitnessAssemblyStep
}

/**
 * Checked content split as the reference merge does it. Arrays are copied on every access.
 */
class AssembledFitnessData internal constructor(private val deviceId: ByteArray, private val body: ByteArray) {
    fun deviceId(): ByteArray = deviceId.copyOf()
    fun body(): ByteArray = body.copyOf()

    /** Null unless the identifier is a sport record of the verified layout. */
    fun sportRecordId(): SportRecordId? = SportRecordId.decode(deviceId)

    /**
     * Same bytes as generateCompleteData for a sport identifier: the seven-byte server identifier
     * (timestamp LE, timezone, version, sport type) followed by the body.
     */
    fun serverPrefixedBlock(): ByteArray? {
        val id = sportRecordId() ?: return null
        val prefix = ByteBuffer.allocate(SERVER_ID_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(id.timestamp.toInt())
            .put(id.timezoneQuarterHours.toByte())
            .put(id.version.toByte())
            .put(id.sportTypeCode.toByte())
            .array()
        return prefix + body
    }

    /** Connects with the existing reader. Null for other data kinds or unsupported headers. */
    fun outdoorSportBlock(): OutdoorSportBlock? {
        val block = serverPrefixedBlock() ?: return null
        return OutdoorSportBlock.decode(deviceId, block)
    }

    override fun toString() = "AssembledFitnessData(body=${body.size} bytes)"

    private companion object {
        const val SERVER_ID_LENGTH = 7
    }
}
