package dev.mifitrea.data.sportrecord

/** Pause and state indicator from the isolated field in an outdoor sport record. */
data class OutdoorSportSummaryStatus(val isPaused: Boolean, val stateCode: Int) {
    companion object {
        private const val MIN_RECORD_VERSION = 2
        private const val PAUSE_MASK = 0x80
        private const val STATE_MASK = 0x7f
        private const val RAW_PAUSED_STATE = 32
        private const val NORMALIZED_PAUSED_STATE = 128

        /** The caller supplies the extracted field and the signed version from the record identifier. */
        fun decode(field: ByteArray, recordVersion: Int): OutdoorSportSummaryStatus? {
            if (field.size != 1 || recordVersion !in MIN_RECORD_VERSION..Byte.MAX_VALUE.toInt()) {
                return null
            }

            val encoded = field[0].toInt()
            val isPaused = (encoded and PAUSE_MASK) == 0
            val rawState = encoded and STATE_MASK
            val stateCode = if (isPaused && rawState == RAW_PAUSED_STATE) NORMALIZED_PAUSED_STATE else rawState
            return OutdoorSportSummaryStatus(isPaused, stateCode)
        }
    }
}
