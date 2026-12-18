package dev.mifitrea.data.scale

import dev.mifitrea.data.scaleprotocol.*
import dev.mifitrea.data.scaleprotocol.strict.StrictSyntheticBeacons as B
import dev.mifitrea.data.scaleprotocol.strict.hex
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ScaleScanTest {
    private val now = Clock.fixed(Instant.ofEpochSecond(1700000011), ZoneOffset.UTC)
    private fun scan(vararg data: String, clock: Clock = now) =
        ScaleScan({ address ->
            assertEquals(B.MAC, address)
            data.asFlow().map(::hex)
        }, clock)

    @Test fun diagnosticNeverDecodes() = runTest {
        val signal = scan(B.MEASUREMENT).receive(B.MAC.lowercase(), null) as ScanOutcome.Signal
        assertEquals(0x30D9, signal.productId)
        assertTrue(signal.encrypted)
        assertEquals(24, signal.bytes)
        assertEquals(5, signal.version)
    }

    @Test fun repeatAndBothFrequenciesGiveOneStablePreview() = runTest {
        val preview = scan(B.MEASUREMENT, B.MEASUREMENT, B.HIGH_FREQUENCY)
            .receive(B.MAC, B.KEY) as ScanOutcome.Preview
        val plain = preview.reading(null)
        assertEquals(ScaleOrigin.DEVICE, plain.origin)
        assertEquals(mapOf(ScaleMetric.WEIGHT to 72.5, ScaleMetric.HEART_RATE to 68.0), plain.values)
        assertEquals(512.3, preview.measurement.impedance50kOhm)
        assertEquals(498.7, preview.measurement.impedance250kOhm)
        val estimated = preview.reading(BodyProfile(174.0, 36, BiologicalSex.MALE))
        assertTrue(ScaleMetric.BMI in estimated.calculated)
        assertFalse(ScaleMetric.WEIGHT in estimated.calculated)
        val again = scan(B.MEASUREMENT, B.HIGH_FREQUENCY, clock = Clock.offset(now, java.time.Duration.ofSeconds(8)))
            .receive(B.MAC, B.KEY) as ScanOutcome.Preview
        assertEquals(plain, again.reading(null))
    }

    @Test fun independentDecoderAgreesOnBothSyntheticPackets() {
        val a = S400MeasurementAssembler()
        val events = listOf(B.MEASUREMENT, B.HIGH_FREQUENCY).flatMap {
            a.accept(B.frame(it).frameCounter, S400AdvertisementDecoder.decode(B.decrypted(it).objects)!!, now.instant())
        }
        val completed = events.filterIsInstance<S400MeasurementAssembler.Event.Completed>().single().weighing
        assertEquals(72.5, completed.weightKg, 0.001)
        assertEquals(68, completed.heartRateBpm)
        assertEquals(512.3, completed.lowImpedanceOhm)
        assertEquals(498.7, completed.highImpedanceOhm)
    }

    @Test fun socksDoNotInventPulseOrImpedance() = runTest {
        val preview = scan(B.WEIGHT_ONLY).receive(B.MAC, B.KEY) as ScanOutcome.Preview
        assertEquals(mapOf(ScaleMetric.WEIGHT to 95.7), preview.reading(null).values)
        assertNull(preview.measurement.impedance50kOhm)
    }

    @Test fun neverSaveIncompleteOldOrAlteredData() = runTest {
        assertEquals(ScanOutcome.Issue.PARTIAL, scan(B.MEASUREMENT, B.STEPPED_OFF).receive(B.MAC, B.KEY))
        assertEquals(ScanOutcome.Issue.PARTIAL, scan(B.MEASUREMENT).receive(B.MAC, B.KEY))
        assertEquals(ScanOutcome.Issue.AUTH, scan(B.MEASUREMENT.dropLast(2) + "00").receive(B.MAC, B.KEY))
        assertEquals(ScanOutcome.Issue.CLOCK, scan(B.WEIGHT_ONLY, clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)).receive(B.MAC, B.KEY))
        assertEquals(ScanOutcome.Issue.TIMEOUT, scan(B.HIGH_FREQUENCY).receive(B.MAC, B.KEY))
        assertEquals(ScanOutcome.Issue.FORMAT, scan(B.MEASUREMENT).receive("invalid", B.KEY))
    }

    @Test fun timeoutAndCancelReleaseRadioAndWipeKey() = runTest {
        var closed = 0
        val s = ScaleScan({ flow { try { awaitCancellation() } finally { closed++ } } }, now)
        val key = B.KEY
        assertEquals(ScanOutcome.Issue.TIMEOUT, s.receive(B.MAC, key))
        assertTrue(key.copyBytes().all { it == 0.toByte() })
        val key2 = B.KEY
        val task = launch { s.receive(B.MAC, key2) }
        yield()
        task.cancelAndJoin()
        assertTrue(task.isCancelled)
        assertEquals(2, closed)
        assertTrue(key2.copyBytes().all { it == 0.toByte() })
    }

    @Test fun permissionAndAdapterFailures() = runTest {
        assertEquals(ScanOutcome.Issue.PERMISSION, ScaleScan({ throw SecurityException() }).receive(B.MAC, null))
        assertEquals(ScanOutcome.Issue.UNAVAILABLE, ScaleScan({ throw IllegalStateException() }).receive(B.MAC, null))
    }
}
