package dev.mifitrea.data.bandprotocol.daily

import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuerpos diarios sintéticos escritos a mano según la disposición documentada y las hipótesis vigentes. */
class DailyDecodersTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun <T> ok(d: DailyDecode<T>): T = (d as DailyDecode.Ok<T>).value

    private enum class K { X, Y, Z, W }

    private val layout = listOf(
        GroupSpec(2, listOf(FieldSpec(K.X, 8, 8), FieldSpec(K.Y, 0, 8))),
        GroupSpec(1, listOf(FieldSpec(K.Z, 0, 8))),
        GroupSpec(1, listOf(FieldSpec(K.W, 4, 4))),
    )

    @Test
    fun groupReaderUsesNibblesAndFieldBits() {
        // g0 = E (presente, X e Y válidos) · g1 = 0 (ausente) · g2 = 8 (presente, sin campos válidos).
        val r = GroupedRecordReader.create(layout, bytes(0xE0, 0x80), version = 1)!!
        assertTrue(r.isPresent(0))
        assertFalse(r.isPresent(1))
        assertEquals(3, r.recordWidth)
        assertEquals(mapOf(K.X to 0x12L, K.Y to 0x34L), r.read(bytes(0x34, 0x12, 0xFF), 0))
        // Solo el bit 2 (primer campo) activo.
        val onlyFirst = GroupedRecordReader.create(layout, bytes(0xC0, 0x80), version = 1)!!
        assertEquals(mapOf(K.X to 0x12L), onlyFirst.read(bytes(0x34, 0x12, 0xFF), 0))
    }

    @Test
    fun groupReaderBitNumberingIsSwitchable() {
        val r = GroupedRecordReader.create(layout, bytes(0xE0, 0x00), version = 1, bitNumbering = DailyHypotheses.BitNumbering.FROM_MSB)!!
        assertEquals(mapOf(K.X to 0x34L, K.Y to 0x12L), r.read(bytes(0x34, 0x12), 0))
    }

    @Test
    fun groupReaderVersionFiltering() {
        val versioned = listOf(GroupSpec(1, listOf(FieldSpec(K.X, 0, 8))), GroupSpec(1, listOf(FieldSpec(K.Y, 0, 8)), minVersion = 3), GroupSpec(1, listOf(FieldSpec(K.Z, 0, 8))))
        // Excluido: v2 solo tiene dos grupos, el segundo nibble es Z.
        val excluded = GroupedRecordReader.create(versioned, bytes(0xCC), version = 2, versionExcludesGroups = true)!!
        assertEquals(mapOf(K.X to 1L, K.Z to 2L), excluded.read(bytes(1, 2), 0))
        // Conservado: el grupo Y ocupa su nibble y su byte, pero sus campos son nulos.
        val kept = GroupedRecordReader.create(versioned, bytes(0xCC, 0xC0), version = 2, versionExcludesGroups = false)!!
        assertEquals(3, kept.recordWidth)
        assertEquals(mapOf(K.X to 1L, K.Z to 3L), kept.read(bytes(1, 2, 3), 0))
        assertNull(GroupedRecordReader.create(versioned, ByteArray(0), version = 3))
    }

    private val activityV2 = FitnessFileId.of(1030, 4, 2, sport = false, dataType = 0, fileType = 0)

    @Test
    fun activityV2DecodesFieldsAndKeepsAbsenceNull() {
        val validity = bytes(0xEE, 0x80, 0xC0, 0xF8)
        val s1 = bytes(0x64, 0x40, 0x85, 0x1F, 0x48, 0x85, 0x0D, 0xAB)
        val s2 = bytes(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        val result = ok(DailyActivityDecoder.decode(activityV2, bytes(0) + validity + s1 + s2 + bytes(1, 2, 3)))
        assertEquals(2, result.samples.size)
        assertTrue(result.truncatedTail)
        assertFalse(result.overflow)
        assertEquals(
            MinuteSample(
                startSecond = 1020, steps = 100, abnormalHr = true, activityType = 2, calories = 5, heartRate = 72,
                totalCalories = 3, energyState = 1, energyStateValue = -5,
            ),
            result.samples[0],
        )
        val second = result.samples[1]
        assertEquals(1080L, second.startSecond)
        assertEquals(0, second.steps)
        assertEquals(false, second.abnormalHr)
        assertNull(second.distance)
        assertNull(second.sportType)
        assertNull(second.spo2)
    }

    @Test
    fun activityV4ReadsLaterGroups() {
        val id = FitnessFileId.of(120, 0, 4, sport = false, dataType = 0, fileType = 0)
        assertEquals(6, DailyActivityDecoder.validityLength(4))
        val validity = bytes(0x00, 0x00, 0x00, 0x0C, 0xC0, 0xC0)
        val result = ok(DailyActivityDecoder.decode(id, bytes(0) + validity + bytes(0x61, 0xFF, 0x02, 0x01)))
        assertEquals(listOf(MinuteSample(startSecond = 120, spo2 = 97, stress = 255, lightValue = 258)), result.samples)
    }

    @Test
    fun activityV1ReadsPreAbnormalGroup() {
        val id = FitnessFileId.of(60, 0, 1, sport = false, dataType = 0, fileType = 0)
        assertEquals(4, DailyActivityDecoder.validityLength(1))
        assertEquals(4, DailyActivityDecoder.validityLength(2))
        assertEquals(5, DailyActivityDecoder.validityLength(3))
        val result = ok(DailyActivityDecoder.decode(id, bytes(0, 0, 0, 0, 0x0C, 0x50)))
        assertEquals(listOf(MinuteSample(startSecond = 60, hrPreAbnormal = 80)), result.samples)
    }

    @Test
    fun activityRejectsWrongInputs() {
        val sleepId = FitnessFileId.of(60, 0, 2, sport = false, dataType = 3, fileType = 0)
        val reportId = FitnessFileId.of(60, 0, 2, sport = false, dataType = 0, fileType = 1)
        val v5 = FitnessFileId.of(60, 0, 5, sport = false, dataType = 0, fileType = 0)
        assertEquals(DailyDecode.Error(DailyDecodeError.WRONG_FILE_KIND), DailyActivityDecoder.decode(sleepId, ByteArray(10)))
        assertEquals(DailyDecode.Error(DailyDecodeError.WRONG_FILE_KIND), DailyActivityDecoder.decode(reportId, ByteArray(10)))
        assertEquals(DailyDecode.Error(DailyDecodeError.UNSUPPORTED_VERSION), DailyActivityDecoder.decode(v5, ByteArray(10)))
        assertEquals(DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER), DailyActivityDecoder.decode(activityV2, ByteArray(4)))
        assertEquals(DailyDecode.Error(DailyDecodeError.EMPTY_RECORD), DailyActivityDecoder.decode(activityV2, ByteArray(7)))
        assertTrue(ok(DailyActivityDecoder.decode(activityV2, ByteArray(5))).samples.isEmpty())
    }

    @Test
    fun activityCapsAtOneDay() {
        // Solo el grupo de pulso (5.º) presente: un byte por muestra.
        val validity = bytes(0x00, 0x00, 0x80, 0x00)
        val result = ok(DailyActivityDecoder.decode(activityV2, bytes(0) + validity + ByteArray(1441) { 60 }))
        assertEquals(1440, result.samples.size)
        assertTrue(result.overflow)
        assertNull(result.samples[0].heartRate)
    }

    private val sleepId = FitnessFileId.of(1_700_000_000, 4, 2, sport = false, dataType = 3, fileType = 0)
    private val sleepReportV2 = bytes(
        82, 70, 60, 1, 2, 0xA4, 0x01, 0x00, 0xF1, 0x53, 0x65, 0x70, 0x53, 0x54, 0x65,
        50, 40, 2, 0x5A, 0x00, 0xF0, 0x00, 0x50, 0x00, 0x0A, 0x00, 85,
    )

    @Test
    fun nightSleepV2ReportAndStates() {
        val states = bytes(0x00, 0xF1, 0x53, 0x65, 1, 0x10, 0xFF, 0x53, 0x65, 2, 0xEE, 0xEE)
        val night = ok(NightSleepDecoder.decode(sleepId, bytes(0) + sleepReportV2 + states))
        val r = night.report
        assertEquals(82, r.totalScore)
        assertEquals(420, r.sleepDuration)
        assertEquals(1_700_000_000L, r.bedTime)
        assertEquals(1_700_025_200L, r.wakeUpTime)
        assertEquals(2, r.awakeCount)
        assertEquals(90, r.deepDuration)
        assertEquals(10, r.awakeDuration)
        assertEquals(85, r.friendlyTotalScore)
        assertEquals(listOf(SleepStatePoint(1_700_000_000, 1), SleepStatePoint(1_700_003_600, 2)), night.states)
        assertTrue(night.truncatedTail)
    }

    @Test
    fun nightSleepV1HasNoFriendlyScore() {
        val id = FitnessFileId.of(1_700_000_000, 4, 1, sport = false, dataType = 3, fileType = 0)
        assertEquals(26, NightSleepDecoder.reportLength(1))
        val night = ok(NightSleepDecoder.decode(id, bytes(0) + sleepReportV2.copyOfRange(0, 26)))
        assertNull(night.report.friendlyTotalScore)
        assertTrue(night.states.isEmpty())
        assertFalse(night.truncatedTail)
        assertEquals(DailyDecode.Error(DailyDecodeError.TRUNCATED_HEADER), NightSleepDecoder.decode(sleepId, bytes(0) + sleepReportV2.copyOfRange(0, 26)))
        assertEquals(DailyDecode.Error(DailyDecodeError.WRONG_FILE_KIND), NightSleepDecoder.decode(activityV2, ByteArray(40)))
    }

    @Test
    fun manualMeasuresV1UsesLengthTable() {
        val id = FitnessFileId.of(1000, 0, 1, sport = false, dataType = 6, fileType = 0)
        val body = bytes(0) +
            bytes(0xE8, 0x03, 0, 0, 1, 72) +
            bytes(0xE9, 0x03, 0, 0, 5, 1, 2, 3, 4, 5, 6) +
            bytes(0xEA, 0x03, 0, 0, 9, 7)
        val m = ok(ManualMeasureDecoder.decode(id, body))
        assertEquals(2, m.measurements.size)
        assertEquals(1000L, m.measurements[0].time)
        assertEquals(ManualMeasureKind.HEART_RATE_GUESS, m.measurements[0].kind)
        assertEquals(72L, m.measurements[0].unsignedValue)
        assertEquals(ManualMeasureKind.BLOOD_PRESSURE, m.measurements[1].kind)
        assertArrayEquals(bytes(1, 2, 3, 4, 5, 6), m.measurements[1].value())
        assertNull(m.measurements[1].unsignedValue)
        assertTrue(m.stoppedEarly)
    }

    @Test
    fun manualMeasuresV2UsesNibbleLength() {
        val id = FitnessFileId.of(1000, 0, 2, sport = false, dataType = 6, fileType = 0)
        val body = bytes(0) + bytes(0x10, 0, 0, 0, 0x24, 0x6E, 0x0E) + bytes(0x11, 0, 0, 0, 0x41, 1, 2)
        val m = ok(ManualMeasureDecoder.decode(id, body))
        assertEquals(1, m.measurements.size)
        assertEquals(4, m.measurements[0].type)
        assertEquals(ManualMeasureKind.TEMPERATURE, m.measurements[0].kind)
        assertEquals(0x0E6EL, m.measurements[0].unsignedValue)
        assertTrue(m.stoppedEarly)
        val clean = ok(ManualMeasureDecoder.decode(id, bytes(0) + bytes(0x10, 0, 0, 0, 0x1A, 9)))
        assertFalse(clean.stoppedEarly)
        assertNull(clean.measurements[0].kind)
    }
}
