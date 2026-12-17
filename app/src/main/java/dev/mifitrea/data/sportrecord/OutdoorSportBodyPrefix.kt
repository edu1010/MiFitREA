package dev.mifitrea.data.sportrecord

/** Values before the samples of a reassembled outdoor sport record. */
data class OutdoorSportBodyPrefix(
    val initialValue: Float,
    val encodedStartSeconds: Long,
    val declaredSampleCount: Int,
    val summaryStatus: OutdoorSportSummaryStatus?,
    val samplesOffsetInBody: Int,
) {
    companion object {
        private const val BASE_PREFIX_SIZE = 3 * Int.SIZE_BYTES

        /** Returns null for a truncated prefix or an invalid count. The sample tail is unvalidated. */
        fun decode(block: OutdoorSportBlock): OutdoorSportBodyPrefix? {
            val version = block.id.version
            val summarySize = when (version) {
                1 -> 0
                2 -> 1
                else -> return null
            }
            val prefixSize = BASE_PREFIX_SIZE + summarySize
            val body = block.body()
            if (body.remaining() < prefixSize) return null

            val initialValue = body.float
            val encodedStartSeconds = body.int.toLong()
            val declaredSampleCount = body.int
            if (declaredSampleCount < 0) return null

            val summary = if (summarySize == 0) {
                null
            } else {
                OutdoorSportSummaryStatus.decode(byteArrayOf(body.get()), version) ?: return null
            }

            return OutdoorSportBodyPrefix(
                initialValue = initialValue,
                encodedStartSeconds = encodedStartSeconds,
                declaredSampleCount = declaredSampleCount,
                summaryStatus = summary,
                samplesOffsetInBody = prefixSize,
            )
        }
    }
}
