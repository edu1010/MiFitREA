package dev.mifitrea.ui.charts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class ClockTextTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val spanish = Locale.forLanguageTag("es-ES")
    private fun utc(text: String): Instant = Instant.parse(text)
    private fun style(from: String, to: String) = clockStyle(madrid, utc(from), utc(to))

    @Test
    fun anOrdinarySpanNeedsOnlyTheTime() {
        assertEquals(ClockStyle(), style("2026-11-14T09:00:00Z", "2026-11-14T10:00:00Z"))
    }

    @Test
    fun crossingLocalMidnightAddsTheDate() {
        // 23:50 to 00:20 in Madrid, while UTC stays on the same day.
        val style = style("2026-01-10T22:50:00Z", "2026-01-10T23:20:00Z")
        assertEquals(ClockStyle(showDate = true), style)
        val after = formatClock(utc("2026-01-10T23:20:00Z"), madrid, spanish, style)
        assertTrue(after, after.startsWith("11 ") && after.endsWith("0:20"))
    }

    @Test
    fun theRepeatedHourIsToldApartByItsOffset() {
        val style = style("2026-10-25T00:30:00Z", "2026-10-25T01:30:00Z")
        assertEquals(ClockStyle(showOffset = true), style)
        val first = formatClock(utc("2026-10-25T00:30:00Z"), madrid, spanish, style)
        val second = formatClock(utc("2026-10-25T01:30:00Z"), madrid, spanish, style)
        assertNotEquals(first, second)
        assertTrue(first, first.endsWith("2:30 (UTC+02:00)"))
        assertTrue(second, second.endsWith("2:30 (UTC+01:00)"))
    }

    @Test
    fun aSpanInsideOneOccurrenceOfTheRepeatedHourStillShowsTheOffset() {
        assertTrue(style("2026-10-25T01:10:00Z", "2026-10-25T01:40:00Z").showOffset)
    }

    @Test
    fun theSpringJumpAddsTheOffset() {
        assertTrue(style("2026-03-29T00:30:00Z", "2026-03-29T01:30:00Z").showOffset)
    }

    @Test
    fun utcIsWrittenInFull() {
        assertEquals("UTC+00:00", offsetText(ZoneOffset.UTC))
        assertEquals("UTC+05:30", offsetText(ZoneOffset.ofHoursMinutes(5, 30)))
    }
}
