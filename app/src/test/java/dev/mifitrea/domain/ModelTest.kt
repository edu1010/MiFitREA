package dev.mifitrea.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration

class ModelTest {

    @Test fun t01_interior_veinte_minutos_con_pausa_da_dieciocho_activos_y_sin_ruta() {
        val s = DemoSessions.t01
        assertEquals(Duration.ofMinutes(20), s.elapsed)
        assertEquals(Duration.ofMinutes(18), s.activeDuration)
        assertNull(s.route)
        assertNull("distancia no declarada queda ausente, no 0", s.totals.distanceM)
        assertEquals(Provenance.DEMO, s.source.provenance)
        assertEquals(Completeness.COMPLETE, s.completeness)
    }

    @Test fun t01_el_hueco_de_pulso_se_conserva_sin_interpolar() {
        val hr = DemoSessions.t01.series(SampleType.HEART_RATE)!!
        val gaps = hr.gaps()
        assertEquals(2, gaps.size) // pausa + pérdida de sensor
        assertTrue(gaps.any { it.start == madrid("2026-11-10T18:07:50") && it.end == madrid("2026-11-10T18:10:00") })
        assertTrue(gaps.any { it.start == madrid("2026-11-10T18:11:50") && it.end == madrid("2026-11-10T18:13:30") })
        assertTrue(hr.points.none { it.time in TimeInterval(madrid("2026-11-10T18:12:00"), madrid("2026-11-10T18:13:30")) })
    }

    @Test fun t02_demo_exterior_con_ruta_vueltas_y_dos_pausas() {
        val s = DemoSessions.t02
        assertEquals(Duration.ofMinutes(41), s.activeDuration)
        assertEquals(RouteOrigin.PHONE_GPS, s.route!!.origin)
        assertEquals(3, s.laps.size)
        assertTrue(s.route!!.points.none { p -> (s.pauses as Pauses.Documented).intervals.any { p.time in it } })
    }

    @Test fun pausas_desconocidas_no_inventan_tiempo_activo() {
        val s = DemoSessions.t01.copy(pauses = Pauses.Unknown)
        assertNull(s.activeDuration)
        val declared = s.copy(totals = s.totals.copy(activeDuration = Duration.ofMinutes(17)))
        assertEquals(Duration.ofMinutes(17), declared.activeDuration)
    }

    @Test fun energia_activa_y_total_independientes_y_coherentes() {
        assertEquals(160.0, DemoSessions.t01.totals.energy.activeKcal!!, 0.0)
        assertEquals(190.0, DemoSessions.t01.totals.energy.totalKcal!!, 0.0)
        assertNull(Energy(activeKcal = 50.0).totalKcal)
        expectInvalid { Energy(activeKcal = 200.0, totalKcal = 100.0) }
    }

    @Test fun invariantes_rechazan_datos_incoherentes() {
        val t = DemoSessions.t01
        expectInvalid { TimeInterval(t.interval.end, t.interval.start) }
        expectInvalid { t.copy(pauses = Pauses.Documented(listOf(TimeInterval(t.interval.end, t.interval.end.plusSeconds(60))))) }
        expectInvalid { t.copy(pauses = Pauses.Documented(listOf(
            TimeInterval(madrid("2026-11-10T18:01:00"), madrid("2026-11-10T18:05:00")),
            TimeInterval(madrid("2026-11-10T18:04:00"), madrid("2026-11-10T18:06:00"))))) }
        expectInvalid { Route(RouteOrigin.PHONE_GPS, emptyList()) }
        expectInvalid { RoutePoint(t.interval.start, 91.0, 0.0) }
        expectInvalid { Source("x", Provenance.DIRECT, intermediary = "archivo") }
        expectInvalid { t.copy(duplicateOf = t.key) }
        expectInvalid { SampleSeries(SampleType.HEART_RATE, null, listOf(Sample(t.interval.start, 1.0), Sample(t.interval.start, 2.0))) }
    }

    private fun expectInvalid(block: () -> Unit) {
        try { block(); fail("se esperaba IllegalArgumentException") } catch (_: IllegalArgumentException) {}
    }
}
