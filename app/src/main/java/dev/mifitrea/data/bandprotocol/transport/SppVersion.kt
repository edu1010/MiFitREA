package dev.mifitrea.data.bandprotocol.transport

/** Queue inferred from a version response only. No fallback on a malformed or missing response. */
enum class SppQueue { V1, V2 }

/**
 * Reads one complete initial SPP version response, before either transport is selected.
 * The application firmware version and the VERSION TLV inside L1 are unrelated to this response.
 * This only classifies transport framing. It cannot identify a device or authenticate a session.
 */
object SppVersion {
    const val READ_TIMEOUT_MS = 5_000L

    fun classify(packet: ByteArray): SppQueue? {
        // Three preamble bytes, flags, length, three envelope fields, version and terminator.
        if (packet.size < 12 || packet[0] != 0xBA.toByte() || packet[1] != 0xDC.toByte() ||
            packet[2] != 0xFE.toByte() || packet.last() != 0xEF.toByte()
        ) return null
        // Only the two high flag bits are permitted. The low nibble must be the version channel (0).
        if (SppFrameCodec.u16(packet, 3) and 0x3FFF != 0) return null
        val length = SppFrameCodec.u16(packet, 5)
        if (length !in 4..Short.MAX_VALUE.toInt() || packet.size != length + 8) return null
        // The reference checks the first character of the signed decimal version string.
        return when (packet[10].toString().first()) {
            '2', '3' -> SppQueue.V2
            else -> SppQueue.V1
        }
    }

    /** Structural check only. Peer parameters can differ from these phone defaults. */
    fun matchesPhoneStart(command: L1Command): Boolean =
        command.knownCode == L1CommandCode.START_REQ && command.config.size == 4 &&
            command.find(L1ConfigType.VERSION)?.value()?.contentEquals(byteArrayOf(1, 0, 0)) == true &&
            command.mps == 64512 && command.txWindow == 32 && command.sendTimeout == 10000
}
