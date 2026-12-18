package dev.mifitrea.data.bandprotocol.daily

import dev.mifitrea.data.bandprotocol.fitness.DailyDataType
import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId

/*
 * Sueño nocturno (`NightSleepParser`, dailyType 3). BAND10-PROTOCOLO.md §4.
 * Confirmado: informe de campos sucesivos little-endian con anchuras fijas (friendlyTotalScore desde v2) y
 * después registros de instante (4 B) + estado (1 B). Sin verificar: unidades, códigos de estado y la
 * cabecera del cuerpo (ver [DailyHypotheses]).
 */

/** Valores brutos del informe. Duraciones probablemente en minutos (hipótesis). */
data class NightSleepReport(
    val totalScore: Int,
    val qualityScore: Int,
    val durationScore: Int,
    val sleepSummary: Int,
    val sleepAdvice: Int,
    val sleepDuration: Int,
    val bedTime: Long,
    val wakeUpTime: Long,
    val recoveryScore: Int,
    val nervousScore: Int,
    val awakeCount: Int,
    val deepDuration: Int,
    val lightDuration: Int,
    val remDuration: Int,
    val awakeDuration: Int,
    /** Solo desde la versión 2. */
    val friendlyTotalScore: Int?,
)

/** Cambio de estado en [time] (misma escala que bedTime). [code] sin significado verificado. */
data class SleepStatePoint(val time: Long, val code: Int)

data class NightSleep(
    val id: FitnessFileId,
    val report: NightSleepReport,
    val states: List<SleepStatePoint>,
    val truncatedTail: Boolean,
)

object NightSleepDecoder {
    val SUPPORTED_VERSIONS = 1..2
    private val REPORT_WIDTHS = intArrayOf(1, 1, 1, 1, 1, 2, 4, 4, 1, 1, 1, 2, 2, 2, 2)
    const val STATE_RECORD_LENGTH = 5

    fun reportLength(version: Int): Int = REPORT_WIDTHS.sum() + if (version >= 2) 1 else 0

    fun decode(id: FitnessFileId, body: ByteArray): DailyDecode<NightSleep> {
        if (id.isSport || id.dailyType != DailyDataType.NIGHT_SLEEP) return DailyDecode.Error(DailyDecodeError.WRONG_FILE_KIND)
        val version = id.version
        if (version !in SUPPORTED_VERSIONS) return DailyDecode.Error(DailyDecodeError.UNSUPPORTED_VERSION)
        val data = DailyBody.split(body, DailyHypotheses.NIGHT_SLEEP_VALIDITY_LENGTH)?.data
            ?: return DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER)
        if (data.size < reportLength(version)) return DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER)

        val values = LongArray(REPORT_WIDTHS.size)
        var pos = 0
        for ((i, w) in REPORT_WIDTHS.withIndex()) {
            values[i] = data.uLe(pos, w)
            pos += w
        }
        val friendly = if (version >= 2) (data[pos++].toInt() and 0xFF) else null
        val report = NightSleepReport(
            totalScore = values[0].toInt(), qualityScore = values[1].toInt(), durationScore = values[2].toInt(),
            sleepSummary = values[3].toInt(), sleepAdvice = values[4].toInt(), sleepDuration = values[5].toInt(),
            bedTime = values[6], wakeUpTime = values[7], recoveryScore = values[8].toInt(), nervousScore = values[9].toInt(),
            awakeCount = values[10].toInt(), deepDuration = values[11].toInt(), lightDuration = values[12].toInt(),
            remDuration = values[13].toInt(), awakeDuration = values[14].toInt(), friendlyTotalScore = friendly,
        )
        val states = ArrayList<SleepStatePoint>()
        while (data.size - pos >= STATE_RECORD_LENGTH) {
            states += SleepStatePoint(data.u32le(pos), data[pos + 4].toInt() and 0xFF)
            pos += STATE_RECORD_LENGTH
        }
        return DailyDecode.Ok(NightSleep(id, report, states, truncatedTail = pos != data.size))
    }
}
