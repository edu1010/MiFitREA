package dev.mifitrea.data.health

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.ui.health.DayActivity
import dev.mifitrea.ui.health.EffortLevel
import dev.mifitrea.ui.health.HealthDemo
import dev.mifitrea.ui.health.HealthOrigin
import dev.mifitrea.ui.health.SleepNight
import dev.mifitrea.ui.health.SleepSpan
import dev.mifitrea.ui.health.SleepStage
import dev.mifitrea.ui.health.TimedValue
import dev.mifitrea.ui.health.VitalityDay
import dev.mifitrea.ui.home.HealthViewModel
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Todo con datos sintéticos. Zona con cambio de hora para no depender de UTC. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HealthRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val zone = ZoneId.of("Europe/Madrid")
    private val day = LocalDate.of(2026, 10, 25) // cambio de hora
    private val received = Instant.parse("2026-10-25T10:00:00Z")
    private val name = "health-test.db"
    private var db = open()
    private var repo = HealthRepository(db)

    private fun open() = Room.databaseBuilder(context, HealthDatabase::class.java, name).build()

    @After fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    private fun batch(
        origin: HealthOrigin = HealthOrigin.DEVICE,
        until: Instant = received,
        activity: List<DayActivity> = emptyList(),
        sleep: List<SleepNight> = emptyList(),
        heartRate: List<TimedValue> = emptyList(),
        spo2: List<TimedValue> = emptyList(),
        vitality: List<VitalityDay> = emptyList(),
    ) = BandHealthBatch(
        origin, HealthProvenance("band-local-1", if (origin == HealthOrigin.DEVICE) "9.9.9-test" else null, received),
        until, activity, sleep, heartRate, spo2, vitality = vitality,
    )

    private fun at(hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toInstant()

    private fun night(): SleepNight {
        val bed = day.minusDays(1).atTime(23, 30).atZone(zone).toInstant()
        val a = SleepSpan(SleepStage.LIGHT, bed.plusSeconds(600), bed.plusSeconds(3_600))
        val b = SleepSpan(SleepStage.DEEP, a.end, a.end.plusSeconds(5_400))
        val c = SleepSpan(SleepStage.REM, b.end, b.end.plusSeconds(1_800))
        return SleepNight(day, bed, c.end.plusSeconds(300), zone, listOf(a, b, c), score = null, latency = Duration.ofMinutes(10))
    }

    private class RecordingSource(private val result: (Instant?) -> BandHealthFetch) : BandHealthSource {
        override val id = "fake-band"
        val asked = mutableListOf<Instant?>()
        override suspend fun fetch(since: Instant?): BandHealthFetch = result(since).also { asked += since }
    }

    @Test fun demoSyncTwiceDoesNotDuplicate() = runBlocking<Unit> {
        val clock = Clock.fixed(received, zone)
        val source = DemoBandHealthSource(clock)
        val first = repo.sync(source) as HealthSyncResult.Imported
        val total = first.counts.added
        assertTrue(total > 0)
        assertEquals(HealthImportCounts(), first.counts.copy(added = 0))
        val samples = db.dao().sampleCount()

        val second = repo.sync(source) as HealthSyncResult.Imported
        assertEquals(HealthImportCounts(unchanged = total), second.counts)
        assertEquals(samples, db.dao().sampleCount())

        val shown = repo.observe(zone).first()!!
        val expected = HealthDemo.data(LocalDate.now(clock), zone)
        assertEquals(HealthOrigin.DEMO, shown.origin)
        assertEquals(expected.activity, shown.activity)
        assertEquals(expected.sleep, shown.sleep)
        assertEquals(expected.heartRate, shown.heartRate)
        assertEquals(expected.vitality, shown.vitality)
    }

    @Test fun demoNeverAppearsAsRealAndRealHidesDemo() = runBlocking<Unit> {
        repo.sync(DemoBandHealthSource(Clock.fixed(received, zone)))
        assertNull(repo.observeReal(zone).first())
        assertEquals(HealthOrigin.DEMO, repo.observe(zone).first()!!.origin)

        repo.import(batch(activity = listOf(DayActivity(day, steps = 3_200))))
        val shown = repo.observe(zone).first()!!
        assertEquals(HealthOrigin.DEVICE, shown.origin)
        assertEquals(listOf(DayActivity(day, steps = 3_200)), shown.activity)
        assertTrue(shown.sleep.isEmpty() && shown.heartRate.isEmpty() && shown.vitality.isEmpty())
        assertEquals(shown, repo.observeReal(zone).first())
    }

    @Test fun absenceIsNullAndZeroIsKept() = runBlocking<Unit> {
        repo.import(batch(activity = listOf(DayActivity(day, steps = 0, activeMinutes = null, activeKcal = null))))
        val a = repo.observeReal(zone).first()!!.activity.single()
        assertEquals(0L, a.steps)
        assertNull(a.activeMinutes)
        assertNull(a.activeKcal)

        // Un lote posterior sin pasos no borra el valor ni lo convierte en 0.
        repo.import(batch(activity = listOf(DayActivity(day, activeMinutes = 12))))
        assertEquals(DayActivity(day, steps = 0, activeMinutes = 12), repo.observeReal(zone).first()!!.activity.single())

        // Un día sin nada medido no crea fila.
        assertEquals(HealthImportCounts(), repo.import(batch(activity = listOf(DayActivity(day.plusDays(1))))))
        assertEquals(1, repo.observeReal(zone).first()!!.activity.size)

        // Un pulso o SpO2 de 0 es ausencia: se rechaza en el lote.
        assertThrows(IllegalArgumentException::class.java) { batch(heartRate = listOf(TimedValue(at(9), 0.0))) }
        assertThrows(IllegalArgumentException::class.java) { batch(spo2 = listOf(TimedValue(at(9), 0.0))) }
        assertThrows(IllegalArgumentException::class.java) { batch(heartRate = listOf(TimedValue(at(9), Double.NaN))) }
    }

    @Test fun emptyStoreIsNullNotZeroes() = runBlocking<Unit> {
        assertNull(repo.observeReal(zone).first())
        assertNull(repo.observe(zone).first())
    }

    @Test fun accumulatedStepsKeepTheLatestTotalWithoutSumming() = runBlocking<Unit> {
        repo.import(batch(activity = listOf(DayActivity(day, steps = 2_000))))
        assertEquals(HealthImportCounts(updated = 1), repo.import(batch(activity = listOf(DayActivity(day, steps = 3_200)))))
        // Repetir un lote antiguo no hace retroceder el acumulado.
        assertEquals(HealthImportCounts(unchanged = 1), repo.import(batch(activity = listOf(DayActivity(day, steps = 2_000)))))
        assertEquals(3_200L, repo.observeReal(zone).first()!!.activity.single().steps)
    }

    @Test fun deviceIsPreferredOverImportedForTheSameDayAndBothAreKept() = runBlocking<Unit> {
        repo.import(batch(HealthOrigin.IMPORTED, activity = listOf(DayActivity(day, steps = 5_000), DayActivity(day.minusDays(1), steps = 7_000))))
        repo.import(batch(HealthOrigin.DEVICE, activity = listOf(DayActivity(day, steps = 3_200))))
        val shown = repo.observeReal(zone).first()!!
        assertEquals(HealthOrigin.DEVICE, shown.origin)
        assertEquals(listOf(7_000L, 3_200L), shown.activity.map { it.steps })
        assertNotNull(db.dao().findActivity(HealthOrigin.IMPORTED, day.toString()))
    }

    @Test fun samplesDedupeByInstantAndLatestValueWins() = runBlocking<Unit> {
        val hr = listOf(TimedValue(at(8), 61.0), TimedValue(at(9), 64.0))
        assertEquals(HealthImportCounts(added = 2), repo.import(batch(heartRate = hr)))
        assertEquals(HealthImportCounts(unchanged = 2), repo.import(batch(heartRate = hr)))
        assertEquals(HealthImportCounts(updated = 1, unchanged = 1), repo.import(batch(heartRate = listOf(hr[0], TimedValue(at(9), 66.0)))))
        assertEquals(listOf(61.0, 66.0), repo.observeReal(zone).first()!!.heartRate.map { it.value })
        assertThrows(IllegalArgumentException::class.java) { batch(heartRate = hr + hr[0]) }
    }

    @Test fun sleepAndProvenanceSurviveReopen() = runBlocking<Unit> {
        val n = night()
        val vit = VitalityDay(day, 25, mapOf(EffortLevel.LOW to 20, EffortLevel.HIGH to 5))
        repo.import(batch(sleep = listOf(n), spo2 = listOf(TimedValue(at(3), 96.0)), vitality = listOf(vit)))
        db.close()
        db = open()
        repo = HealthRepository(db)
        val shown = repo.observeReal(zone).first()!!
        assertEquals(listOf(n), shown.sleep)
        assertNull(shown.sleep.single().score)
        assertEquals(listOf(vit), shown.vitality)
        assertNull(shown.vitality.single().byLevel[EffortLevel.MEDIUM])
        assertEquals(received, shown.updatedAt)
        val row = db.dao().findSample(HealthOrigin.DEVICE, HealthMetric.SPO2, at(3).epochSecond, 0)!!
        assertEquals("band-local-1", row.source.device)
        assertEquals("9.9.9-test", row.source.firmware)

        // Misma noche: sin cambios. Con puntuación: se actualiza y conserva la latencia.
        assertEquals(HealthImportCounts(unchanged = 1), repo.import(batch(sleep = listOf(n))))
        assertEquals(HealthImportCounts(updated = 1), repo.import(batch(sleep = listOf(n.copy(score = 81, latency = null)))))
        val again = repo.observeReal(zone).first()!!.sleep.single()
        assertEquals(81, again.score)
        assertEquals(Duration.ofMinutes(10), again.latency)
        assertEquals(n.spans, again.spans)
    }

    @Test fun unavailableSourceIsPendingAndWritesNothing() = runBlocking<Unit> {
        val result = repo.sync(UnavailableBandHealthSource())
        assertEquals(HealthSyncResult.Pending(BandHealthPending.DECODER_MISSING), result)
        assertNull(repo.cursor("band10"))
        assertNull(repo.observe(zone).first())
    }

    @Test fun cursorAdvancesOnlyAfterAStoredBatch() = runBlocking<Unit> {
        val later = received.plusSeconds(3_600)
        var next: BandHealthFetch = BandHealthFetch.Received(batch(heartRate = listOf(TimedValue(at(8), 60.0))))
        val source = RecordingSource { next }
        repo.sync(source)
        next = BandHealthFetch.Pending(BandHealthPending.NO_LINK)
        repo.sync(source)
        next = BandHealthFetch.Received(batch(until = later))
        repo.sync(source)
        // Un lote atrasado no hace retroceder el avance.
        next = BandHealthFetch.Received(batch(until = received))
        repo.sync(source)
        repo.sync(source)
        assertEquals(listOf(null, received, received, later, later), source.asked)
    }

    @Test fun schemaIsExported() {
        val schema = File("schemas/dev.mifitrea.data.health.HealthDatabase/${HealthDatabase.VERSION}.json")
        assertTrue("esquema exportado en ${schema.absolutePath}", schema.isFile)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun viewModelShowsPendingAndOnlyRealData() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            repo.sync(DemoBandHealthSource(Clock.fixed(received, zone)))
            val model = HealthViewModel(repo, UnavailableBandHealthSource(), zone)
            withTimeout(5_000) { while (model.state.value.loading || model.state.value.syncing) delay(10) }
            assertEquals(BandHealthPending.DECODER_MISSING, model.state.value.pending)
            assertNull(model.state.value.data)

            repo.import(batch(activity = listOf(DayActivity(day, steps = 3_200))))
            withTimeout(5_000) { while (model.state.value.data == null) delay(10) }
            assertEquals(HealthOrigin.DEVICE, model.state.value.data!!.origin)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
