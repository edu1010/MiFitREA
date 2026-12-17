package dev.mifitrea.data.local

import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.FragmentKind
import dev.mifitrea.domain.Lap
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** Códec sin Android: se ejecuta en JVM pura (no necesita Robolectric). Datos ficticios. */
class BinaryCodecTest {

    private val t0 = Instant.parse("2026-03-29T00:59:59.999999999Z")
    private val key = SessionKey("band10-ble", "codec-1")

    @Test fun muestras_exactas_en_trozos_acotados() {
        val values = doubleArrayOf(0.0, -0.0, Double.MIN_VALUE, Double.MAX_VALUE, 0.1 + 0.2, Double.NaN, Double.NEGATIVE_INFINITY, 1.0 / 3.0)
        val n = BinaryCodec.SAMPLES_PER_CHUNK * 2 + 17
        val pts = List(n) { Sample(t0.plusNanos(it * 1_000_003L), values[it % values.size]) }
        val chunks = BinaryCodec.encodeSamples(pts)
        assertEquals(3, chunks.size)
        assertEquals(listOf(BinaryCodec.SAMPLES_PER_CHUNK, BinaryCodec.SAMPLES_PER_CHUNK, 17), chunks.map { it.first })
        assertTrue(chunks.all { it.second.size <= BinaryCodec.SAMPLES_PER_CHUNK * 20 })
        val back = BinaryCodec.decodeSamples(chunks)
        assertEquals(pts, back)
        pts.zip(back).forEach { (a, b) -> assertEquals(java.lang.Double.doubleToRawLongBits(a.value), java.lang.Double.doubleToRawLongBits(b.value)) }
        assertTrue(BinaryCodec.encodeSamples(emptyList()).isEmpty())
    }

    @Test fun ruta_con_opcionales_nulos() {
        val pts = List(BinaryCodec.ROUTE_POINTS_PER_CHUNK + 3) {
            RoutePoint(t0.plusMillis(it.toLong()), 89.999999999 - it * 1e-9, -179.5 + it * 1e-9,
                altitudeM = if (it % 2 == 0) null else -12.5, accuracyM = if (it % 3 == 0) null else 4.0 / 3.0)
        }
        val chunks = BinaryCodec.encodeRoute(pts)
        assertEquals(2, chunks.size)
        assertTrue(chunks.all { it.second.size <= BinaryCodec.ROUTE_POINTS_PER_CHUNK * 46 })
        assertEquals(pts, BinaryCodec.decodeRoute(chunks))
    }

    @Test fun fragmentos_de_los_tres_tipos_vuelven_iguales() {
        val summary = SessionFragment.Summary(
            key = key, source = Source(key.sourceId, Provenance.DIRECT), sport = Sport.INDOOR_CYCLING,
            interval = TimeInterval(t0, t0.plusSeconds(3_600)), zone = ZoneOffset.ofHoursMinutes(-3, -30),
            pauses = Pauses.Documented(listOf(TimeInterval(t0.plusSeconds(10), t0.plusSeconds(20).plusNanos(1)))),
            totals = Totals(distanceM = null, steps = 0, energy = Energy(activeKcal = 1.5, totalKcal = null), avgHeartRate = 120, activeDuration = Duration.ofNanos(1)),
            laps = listOf(Lap(1, TimeInterval(t0, t0.plusSeconds(60)), energy = Energy(), avgHeartRate = null)),
            expectedExtra = setOf(FragmentKind.ROUTE, FragmentKind.SAMPLES),
        )
        val unknown = summary.copy(pauses = Pauses.Unknown, laps = emptyList(), expectedExtra = emptySet(),
            source = Source("import-file", Provenance.IMPORTED, "intermediario"), key = SessionKey("import-file", "x"))
        val samples = SessionFragment.Samples(key, SampleSeries(SampleType.SPEED, null, listOf(Sample(t0, 2.75))))
        val route = SessionFragment.RouteData(key, Route(RouteOrigin.IMPORTED, listOf(RoutePoint(t0, 0.0, 0.0))))
        val demo = DemoSessions.all.flatMap(DemoSessions::fragments)
        for (f in listOf(summary, unknown, samples, route) + demo) {
            assertEquals(f, BinaryCodec.decodeFragment(BinaryCodec.encodeFragment(f)))
        }
    }

    @Test fun reparto_y_union_de_bytes() {
        val big = SessionFragment.Samples(key, SampleSeries(SampleType.HEART_RATE, Duration.ofSeconds(1),
            List(10_000) { Sample(t0.plusSeconds(it.toLong()), it.toDouble()) }))
        val bytes = BinaryCodec.encodeFragment(big)
        val parts = BinaryCodec.split(bytes)
        assertEquals((bytes.size + BinaryCodec.PENDING_BYTES_PER_CHUNK - 1) / BinaryCodec.PENDING_BYTES_PER_CHUNK, parts.size)
        assertTrue(parts.all { it.size <= BinaryCodec.PENDING_BYTES_PER_CHUNK })
        assertArrayEquals(bytes, BinaryCodec.join(parts))
        assertEquals(big, BinaryCodec.decodeFragment(BinaryCodec.join(parts)))
    }

    @Test fun datos_truncados_o_sobrantes_se_detectan() {
        val bytes = BinaryCodec.encodeFragment(DemoSessions.fragments(DemoSessions.t02)[0])
        try { BinaryCodec.decodeFragment(bytes.copyOf(bytes.size - 3)); fail("truncado") } catch (_: IllegalStateException) { }
        try { BinaryCodec.decodeFragment(bytes + byteArrayOf(0)); fail("sobrante") } catch (_: IllegalStateException) { }
        val samples = BinaryCodec.encodeSamples(listOf(Sample(t0, 1.0)))
        try { BinaryCodec.decodeSamples(listOf(2 to samples[0].second)); fail("recuento falso") } catch (_: IllegalStateException) { }
    }
}
