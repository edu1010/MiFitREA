package dev.mifitrea.data.sportrecord

/** Time and pulse from the verified outdoor record layouts. */
data class OutdoorSportSample(val endOffsetSeconds: Int, val heartRate: Int?)

data class OutdoorSportSamples(
    val declaredSampleCount: Int,
    val samples: List<OutdoorSportSample>,
) {
    val hasAllDeclaredSamples: Boolean get() = samples.size == declaredSampleCount

    companion object {
        private const val GROUP_PRESENT = 0x8
        private const val HIGH_FIELD_VALID = 0x4

        /** Returns only complete samples and uses one-based end times relative to the encoded start. */
        fun decode(block: OutdoorSportBlock): OutdoorSportSamples? {
            val prefix = OutdoorSportBodyPrefix.decode(block) ?: return null
            val validity = block.header.validityBytes
            val groups = intArrayOf(validity[0] ushr 4, validity[0] and 0xf, validity[1] ushr 4, validity[1] and 0xf)
            val sampleSize = groups.count { (it and GROUP_PRESENT) != 0 }
            val declared = prefix.declaredSampleCount
            if (declared == 0) return OutdoorSportSamples(0, emptyList())
            if (sampleSize == 0) return null

            val buffer = block.body()
            buffer.position(prefix.samplesOffsetInBody)
            val availableSamples = minOf(declared, buffer.remaining() / sampleSize)
            val hasHeartRate = (groups[1] and (GROUP_PRESENT or HIGH_FIELD_VALID)) ==
                (GROUP_PRESENT or HIGH_FIELD_VALID)
            val heartRateOffset = if ((groups[0] and GROUP_PRESENT) != 0) 1 else 0
            val samples = List(availableSamples) { index ->
                val heartRate = if (hasHeartRate) {
                    buffer.get(prefix.samplesOffsetInBody + index * sampleSize + heartRateOffset).toInt() and 0xff
                } else {
                    null
                }
                OutdoorSportSample(index + 1, heartRate)
            }
            return OutdoorSportSamples(declared, samples)
        }
    }
}
