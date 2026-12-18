package dev.mifitrea.data.bandprotocol.health

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.data.bandprotocol.daily.DailyActivity
import dev.mifitrea.data.bandprotocol.daily.MinuteSample
import dev.mifitrea.data.bandprotocol.daily.NightSleep
import dev.mifitrea.data.bandprotocol.daily.NightSleepReport
import dev.mifitrea.data.bandprotocol.daily.SleepStatePoint
import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId
import dev.mifitrea.data.health.BandHealthPending
import dev.mifitrea.data.health.DemoBandHealthSource
import dev.mifitrea.data.health.HealthDatabase
import dev.mifitrea.data.health.HealthImportCounts
import dev.mifitrea.data.health.HealthRepository
import dev.mifitrea.data.health.HealthSyncResult
import dev.mifitrea.ui.health.HealthOrigin
import dev.mifitrea.ui.health.SleepStage
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Lecturas y «validaciones» inventadas para ejercitar el flujo hasta el repositorio. Ninguna validación de este
 * fichero afirma nada sobre la pulsera real.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DecodedDailyBandSourceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, HealthDatabase::class.java).build()
    private val repo = HealthRepository(db)
    private val zone = ZoneOffset.UTC

    @After fun close() = db.close()

    private val day0 = 1_700_000_000L - 1_700_000_000L % 86400
    private val bed = 1_700_000_000L
    private val wake = 1_700_025_200L
    private val received = Instant.parse("2026-12-01T09:00:00Z")
    private val completeUntil = Instant.parse("2026-12-01T08:00:00Z")

    private val full = DailyValidation(
        firmware = "test-fw",
        reference = "synthetic",
        checks = DailyCheck.entries.toSet(),
        activityVersions = setOf(4),
        sleepVersions = setOf(2),
        sleepCodes = mapOf(1 to SleepStage.LIGHT, 2 to SleepStage.DEEP),
    )

    private fun activity(
        vararg samples: MinuteSample,
        version: Int = 4,
        fileTime: Long = day0,
        truncated: Boolean = false,
    ) = DailyActivity(
        FitnessFileId.of(fileTime, 0, version, sport = false, dataType = 0, fileType = 0),
        samples.toList(),
        truncatedTail = truncated,
        overflow = false,
    )

    private val minutes = arrayOf(
        MinuteSample(day0, steps = 10, heartRate = 70, spo2 = 98, stress = 30),
        MinuteSample(day0 + 60, steps = 5, heartRate = 0, spo2 = 0, stress = 0xFF),
    )

    private fun night(vararg codes: Pair<Long, Int>, score: Int = 82, version: Int = 2) = NightSleep(
        FitnessFileId.of(bed, 0, version, sport = false, dataType = 3, fileType = 0),
        NightSleepReport(score, 70, 60, 1, 2, 420, bed, wake, 50, 40, 2, 90, 240, 80, 10, 85),
        codes.map { (time, code) -> SleepStatePoint(time, code) },
        truncatedTail = false,
    )

    private val goodNight = night(bed to 1, bed + 3_600 to 2)

    private fun data(
        activity: List<DailyActivity> = listOf(activity(*minutes)),
        sleep: List<NightSleep> = listOf(goodNight),
        authenticated: Boolean = true,
        firmware: String? = "test-fw",
        until: Instant? = completeUntil,
    ) = DecodedDaily(
        BandReadingOrigin(authenticated, "band-local-1", firmware), received, until, activity, sleep,
    )

    private class Reader(var next: DailyRead) : BandDailyReader {
        val asked = mutableListOf<Instant?>()
        override suspend fun read(since: Instant?): DailyRead {
            asked += since
            return next
        }
    }

    private fun source(reader: Reader, validation: DailyValidation? = full) =
        DecodedDailyBandSource(reader, validation) { zone }

    private suspend fun real() = repo.observeReal(zone).first()

    private fun pendingOf(result: HealthSyncResult) = (result as HealthSyncResult.Pending).reason

    // ---- puertas ----

    @Test fun withoutValidationNothingIsReadOrStored() = runBlocking<Unit> {
        val reader = Reader(DailyRead.Ready(data()))
        val result = repo.sync(DecodedDailyBandSource(reader) { zone })
        assertEquals(BandHealthPending.DECODER_MISSING, pendingOf(result))
        assertTrue(reader.asked.isEmpty())
        assertNull(real())
        assertNull(repo.cursor("band10"))
    }

    @Test fun aValidationThatEnablesNoMetricIsAsGoodAsNone() = runBlocking<Unit> {
        val reader = Reader(DailyRead.Ready(data()))
        // Sin disposición del registro, el pulso no se puede dar por bueno.
        val onlyHeart = full.copy(checks = setOf(DailyCheck.TIMESTAMPS, DailyCheck.HEART_RATE))
        assertEquals(BandHealthPending.DECODER_MISSING, pendingOf(repo.sync(source(reader, onlyHeart))))
        val noVersions = full.copy(activityVersions = emptySet(), sleepVersions = emptySet())
        assertEquals(BandHealthPending.DECODER_MISSING, pendingOf(repo.sync(source(reader, noVersions))))
        assertTrue(reader.asked.isEmpty())
        assertNull(real())
    }

    @Test fun anUnauthenticatedOriginIsRefused() = runBlocking<Unit> {
        val reader = Reader(DailyRead.Ready(data(authenticated = false)))
        assertEquals(BandHealthPending.NOT_AUTHORIZED, pendingOf(repo.sync(source(reader))))
        assertNull(real())
        assertNull(repo.cursor("band10"))
    }

    @Test fun anotherOrUnknownFirmwareIsNotCoveredByTheValidation() = runBlocking<Unit> {
        for (firmware in listOf("other-fw", null)) {
            val reader = Reader(DailyRead.Ready(data(firmware = firmware)))
            assertEquals(BandHealthPending.DECODER_MISSING, pendingOf(repo.sync(source(reader))))
        }
        assertNull(real())
    }

    @Test fun thePendingReasonOfTheReaderIsKept() = runBlocking<Unit> {
        val reader = Reader(DailyRead.Pending(BandHealthPending.NO_LINK))
        assertEquals(BandHealthPending.NO_LINK, pendingOf(repo.sync(source(reader))))
        assertNull(real())
    }

    @Test fun theOriginRejectsIdentifiersAndTheDemo() {
        assertThrows(IllegalArgumentException::class.java) { BandReadingOrigin(true, "AA:BB:CC:DD:EE:FF", "test-fw") }
        assertThrows(IllegalArgumentException::class.java) { BandReadingOrigin(true, "band aabbccddeeff", "test-fw") }
        assertThrows(IllegalArgumentException::class.java) { BandReadingOrigin(true, DemoBandHealthSource.DEMO_DEVICE, "test-fw") }
        assertThrows(IllegalArgumentException::class.java) { full.copy(reference = " ") }
    }

    // ---- flujo completo ----

    @Test fun validatedReadingsReachTheRepositoryAsDeviceData() = runBlocking<Unit> {
        val reader = Reader(DailyRead.Ready(data()))
        repo.sync(source(reader)) as HealthSyncResult.Imported

        val shown = real()!!
        assertEquals(HealthOrigin.DEVICE, shown.origin)
        assertEquals(listOf(15L), shown.activity.map { it.steps })
        assertNull(shown.activity.single().activeMinutes)
        assertNull(shown.activity.single().activeKcal)
        // El segundo minuto trae valores de ausencia: no aparecen, y no como ceros.
        assertEquals(listOf(70.0), shown.heartRate.map { it.value })
        assertEquals(listOf(98.0), shown.spo2.map { it.value })
        assertEquals(listOf(30.0), shown.stress.map { it.value })
        val night = shown.sleep.single()
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP), night.spans.map { it.stage })
        assertEquals(82, night.score)
        assertEquals(Instant.ofEpochSecond(wake), night.inBedEnd)
        assertTrue(shown.vitality.isEmpty())
        assertEquals(received, shown.updatedAt)
        assertEquals(completeUntil, repo.cursor("band10"))
    }

    @Test fun readingTheSameAgainChangesNothing() = runBlocking<Unit> {
        val reader = Reader(DailyRead.Ready(data()))
        val first = repo.sync(source(reader)) as HealthSyncResult.Imported
        val second = repo.sync(source(reader)) as HealthSyncResult.Imported
        assertEquals(HealthImportCounts(unchanged = first.counts.added), second.counts)
        assertEquals(listOf(null, completeUntil), reader.asked)
    }

    @Test fun theDemoNeverMixesWithBridgedData() = runBlocking<Unit> {
        repo.sync(DemoBandHealthSource(Clock.fixed(received, zone)))
        assertNull(real())
        repo.sync(source(Reader(DailyRead.Ready(data()))))
        val shown = repo.observe(zone).first()!!
        assertEquals(HealthOrigin.DEVICE, shown.origin)
        assertEquals(shown, real())
        assertEquals(1, shown.activity.size)
    }

    // ---- validación parcial y avance ----

    @Test fun onlyTheValidatedMetricsAppearAndTheMarkStaysPut() = runBlocking<Unit> {
        val stepsOnly = full.copy(checks = setOf(DailyCheck.TIMESTAMPS, DailyCheck.ACTIVITY_LAYOUT, DailyCheck.STEPS))
        val reader = Reader(DailyRead.Ready(data()))
        repo.sync(source(reader, stepsOnly))

        val shown = real()!!
        assertEquals(listOf(15L), shown.activity.map { it.steps })
        assertTrue(shown.heartRate.isEmpty() && shown.spo2.isEmpty() && shown.stress.isEmpty() && shown.sleep.isEmpty())
        assertEquals(Instant.EPOCH, repo.cursor("band10"))

        // Al validar el resto, lo que faltaba llega sin haberse saltado nada.
        repo.sync(source(reader, full))
        assertEquals(listOf(null, Instant.EPOCH), reader.asked)
        assertEquals(listOf(70.0), real()!!.heartRate.map { it.value })
        assertEquals(1, real()!!.sleep.size)
        assertEquals(completeUntil, repo.cursor("band10"))
    }

    @Test fun sleepNeedsStagesOrItIsLeftOutInsteadOfShowingZero() = runBlocking<Unit> {
        val noStages = full.copy(checks = full.checks - DailyCheck.SLEEP_STAGES)
        repo.sync(source(Reader(DailyRead.Ready(data())), noStages))
        assertTrue(real()!!.sleep.isEmpty())
        assertEquals(Instant.EPOCH, repo.cursor("band10"))
    }

    @Test fun aNightWithAnUnknownCodeOrNoStatesIsOmittedWhole() = runBlocking<Unit> {
        for (bad in listOf(night(bed to 1, bed + 3_600 to 9), night())) {
            val batch = BandDailyBridge.toBatch(data(sleep = listOf(bad)), full, null, zone)
            assertTrue(batch.sleep.isEmpty())
            assertEquals(Instant.EPOCH, batch.until)
        }
    }

    @Test fun theScoreNeedsItsOwnCheck() {
        val noScore = full.copy(checks = full.checks - DailyCheck.SLEEP_SCORE)
        val batch = BandDailyBridge.toBatch(data(), noScore, null, zone)
        assertNull(batch.sleep.single().score)
        assertEquals(Instant.EPOCH, batch.until)
    }

    @Test fun filesOfUnvalidatedVersionsAreNotUsedAndDoNotAdvanceTheMark() {
        val old = activity(MinuteSample(day0 + 600, steps = 900, heartRate = 150), version = 2)
        val batch = BandDailyBridge.toBatch(
            data(activity = listOf(activity(*minutes), old), sleep = listOf(night(bed to 1, version = 1))),
            full, completeUntil.minusSeconds(60), zone,
        )
        assertEquals(listOf(15L), batch.activity.map { it.steps })
        assertEquals(listOf(70.0), batch.heartRate.map { it.value })
        assertTrue(batch.sleep.isEmpty())
        assertEquals(completeUntil.minusSeconds(60), batch.until)
    }

    @Test fun aTruncatedFileOrAnIncompleteReadKeepsTheMark() {
        val truncated = BandDailyBridge.toBatch(data(activity = listOf(activity(*minutes, truncated = true))), full, null, zone)
        assertEquals(listOf(15L), truncated.activity.map { it.steps })
        assertEquals(Instant.EPOCH, truncated.until)

        val incomplete = BandDailyBridge.toBatch(data(until = null), full, completeUntil, zone)
        assertEquals(completeUntil, incomplete.until)
    }

    @Test fun overlappingFilesDoNotCountAMinuteTwice() {
        val first = activity(MinuteSample(day0, steps = 10, heartRate = 70), MinuteSample(day0 + 60, steps = 5))
        val later = activity(MinuteSample(day0, steps = 12), fileTime = day0 + 1)
        val batch = BandDailyBridge.toBatch(data(activity = listOf(later, first), sleep = emptyList()), full, null, zone)
        assertEquals(listOf(17L), batch.activity.map { it.steps })
        // Un campo ausente en la versión más reciente no borra el que ya había.
        assertEquals(listOf(70.0), batch.heartRate.map { it.value })
    }

    @Test fun aDayWithoutStepValuesStaysAbsent() {
        val batch = BandDailyBridge.toBatch(
            data(activity = listOf(activity(MinuteSample(day0, heartRate = 70))), sleep = emptyList()), full, null, zone,
        )
        assertTrue(batch.activity.isEmpty())
        assertEquals(listOf(70.0), batch.heartRate.map { it.value })
    }
}
