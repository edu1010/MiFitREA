package dev.mifitrea.data.scale

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.home.localReport
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScaleStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val zone = ZoneId.of("Europe/Madrid")
    private val instant = Instant.parse("2026-10-25T01:15:00.123456789Z")
    private val manual = ScaleReading.manual("private-id", instant, zone, 80.0, 200.0)
    private fun open() = Room.databaseBuilder(context, ScaleDatabase::class.java, "measure-test").build()
    private var db = open()
    private val store = ScaleStore(db)
    private val examples = ScaleDemo.readings(LocalDate.of(2026, 10, 25), zone)

    @After fun close() {
        db.close()
        context.deleteDatabase("measure-test")
    }

    @Test fun allIndicatorsSurviveReopen() = runBlocking {
        val full = examples.last().copy(origin = ScaleOrigin.DEVICE)
        assertEquals(25, full.values.size + 1)
        assertNotNull(full.bodyType)
        assertEquals(SaveReading.NEW, store.save(full))
        db.close()
        db = open()
        val reopened = ScaleStore(db)
        assertEquals(full, reopened.readings.first().single())
        assertEquals(SaveReading.UNCHANGED, reopened.save(full))
    }

    @Test fun sameWeightIsNotAnIdentifier() = runBlocking {
        assertEquals(20.0, manual.values.getValue(ScaleMetric.BMI), 0.0001)
        assertEquals(setOf(ScaleMetric.BMI), manual.calculated)
        store.save(manual)
        store.save(manual.copy(id = "later", at = instant.plusSeconds(60)))
        store.save(manual.copy(origin = ScaleOrigin.IMPORTED))
        assertEquals(3, store.readings.first().size)
    }

    @Test fun partialEnrichmentDoesNotOverwrite() = runBlocking {
        val partial = ScaleReading.manual(manual.id, instant, zone, 80.0, null)
        assertNull(partial.values[ScaleMetric.HEART_RATE])
        assertEquals(SaveReading.NEW, store.save(partial))
        assertEquals(SaveReading.ENRICHED, store.save(manual))
        assertEquals(SaveReading.UNCHANGED, store.save(partial))
        assertEquals(SaveReading.CONFLICT, store.save(partial.copy(values = mapOf(ScaleMetric.WEIGHT to 91.0))))
        assertEquals(manual, store.readings.first().single())
    }

    @Test fun demoCannotEnterRealStorageOrReport() = runBlocking {
        assertTrue(runCatching { store.save(examples.first()) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(store.readings.first().isEmpty())
        val report = localReport(DemoSessions.all, examples + manual)
        assertEquals(0, report.getJSONArray("workouts").length())
        assertEquals(1, report.getJSONArray("weighings").length())
        assertFalse(report.toString().contains(manual.id))
        assertFalse(report.toString().contains("route", true))
    }

    @Test fun invalidInputsRejected() {
        listOf(-1.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { ScaleReading.manual("x", instant, zone, bad, null) }
            assertThrows(IllegalArgumentException::class.java) { ScaleReading.manual("x", instant, zone, 60.0, bad) }
        }
    }
}
