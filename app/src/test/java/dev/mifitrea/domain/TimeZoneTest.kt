package dev.mifitrea.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

class TimeZoneTest {
    private val src = DemoSessions.SOURCE
    private val madrid = DemoSessions.MADRID

    @Test fun t06_sesion_que_cruza_medianoche_tiene_una_sola_ficha_en_el_dia_de_inicio() {
        val s = session(src, "noche", Sport.INDOOR_RUN, madrid("2026-11-20T23:40:00"), madrid("2026-11-21T00:25:00"))
        assertEquals(Duration.ofMinutes(45), s.elapsed)
        val days = listOf(s).byLocalDay()
        assertEquals(setOf(LocalDate.parse("2026-11-20")), days.keys)
        assertEquals(1, days.values.flatten().size)
    }

    @Test fun medianoche_local_no_es_medianoche_utc() {
        // 00:30 en Madrid (UTC+1) es 23:30 UTC del día anterior.
        val s = session(src, "madrugada", Sport.OUTDOOR_RUN, madrid("2026-11-21T00:30:00"), madrid("2026-11-21T01:00:00"))
        assertEquals("2026-11-20T23:30:00Z", s.interval.start.toString())
        assertEquals(LocalDate.parse("2026-11-21"), s.localDay())
        assertEquals(LocalDate.parse("2026-11-20"), listOf(s).byLocalDay(ZoneOffset.UTC).keys.single())
    }

    @Test fun cambio_de_marzo_en_madrid_la_hora_que_no_existe() {
        // 29/03/2026: a las 02:00 se pasa a 03:00. De 01:30 a 03:30 locales sólo transcurre una hora.
        val start = madrid("2026-03-29T01:30:00"); val end = madrid("2026-03-29T03:30:00")
        val s = session(src, "marzo", Sport.OUTDOOR_WALK, start, end)
        assertEquals(Duration.ofHours(1), s.elapsed)
        assertEquals(ZoneOffset.ofHours(1), s.localStart().offset)
        assertEquals(ZoneOffset.ofHours(2), s.localEnd().offset)
        assertEquals(LocalDate.parse("2026-03-29"), s.localDay())
    }

    @Test fun cambio_de_octubre_en_madrid_la_hora_repetida() {
        // 25/10/2026: a las 03:00 se vuelve a 02:00. 02:30 ocurre dos veces, con una hora de diferencia.
        val local = LocalDateTime.parse("2026-10-25T02:30:00")
        val first = ZonedDateTime.ofLocal(local, madrid, null).withEarlierOffsetAtOverlap().toInstant()
        val second = ZonedDateTime.ofLocal(local, madrid, null).withLaterOffsetAtOverlap().toInstant()
        val s = session(src, "octubre", Sport.OUTDOOR_WALK, first, second)
        assertEquals(Duration.ofHours(1), s.elapsed)
        assertEquals(s.localStart().toLocalTime(), s.localEnd().toLocalTime())
        assertEquals(ZoneOffset.ofHours(2), s.localStart().offset)
        assertEquals(ZoneOffset.ofHours(1), s.localEnd().offset)
        // T01 con pausa de 2 min a través del cambio: sigue restando 2 min reales.
        val p = TimeInterval(first.plusSeconds(600), first.plusSeconds(720))
        assertEquals(Duration.ofMinutes(58), s.copy(pauses = Pauses.Documented(listOf(p))).activeDuration)
    }

    @Test fun zona_solo_offset_se_conserva_al_viajar() {
        val s = session(src, "viaje", Sport.OUTDOOR_WALK, madrid("2026-07-01T23:30:00"), madrid("2026-07-02T00:10:00"))
            .copy(zone = ZoneOffset.ofHours(-4))
        assertEquals(LocalDate.parse("2026-07-01"), s.localDay())
        assertEquals(LocalDate.parse("2026-07-01"), listOf(s).byLocalDay().keys.single())
        assertEquals(LocalDate.parse("2026-07-01"), listOf(s).byLocalDay(madrid).keys.single())
    }
}
