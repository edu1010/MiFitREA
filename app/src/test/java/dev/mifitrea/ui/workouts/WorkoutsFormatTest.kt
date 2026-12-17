package dev.mifitrea.ui.workouts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class WorkoutsFormatTest {
    private val spanish = Locale.forLanguageTag("es-ES")
    private val english = Locale.US

    @Test
    fun durations() {
        assertEquals("0 s", formatDuration(Duration.ZERO))
        assertEquals("45 s", formatDuration(Duration.ofSeconds(45)))
        assertEquals("18 min", formatDuration(Duration.ofMinutes(18)))
        assertEquals("1 min 30 s", formatDuration(Duration.ofSeconds(90)))
        assertEquals("1 h 5 min", formatDuration(Duration.ofMinutes(65)))
    }

    @Test
    fun distancesAndNumbersFollowTheLocale() {
        assertEquals("3.20 km", formatDistance(3200.0, english))
        assertEquals("3,20 km", formatDistance(3200.0, spanish))
        assertEquals("950 m", formatDistance(950.0, spanish))
        assertEquals("1.00 km", formatDistance(999.6, english))
        assertEquals("12,900", formatWhole(12900.0, english))
        assertEquals("12.900", formatWhole(12900.0, spanish))
    }

    @Test
    fun pace() {
        assertEquals("12:49", formatPace(769))
        assertEquals("5:05", formatPace(305))
    }

    @Test
    fun timesUseTheZoneOfTheSessionAcrossBothClockChanges() {
        val madrid = ZoneId.of("Europe/Madrid")
        fun time(utc: String) = formatTime(Instant.parse(utc), madrid, spanish)
        // Spring: 01:59 is followed by 03:00.
        assertEquals("1:59", time("2026-03-29T00:59:00Z"))
        assertEquals("3:00", time("2026-03-29T01:00:00Z"))
        // Autumn: 02:30 happens twice.
        assertEquals(time("2026-10-25T00:30:00Z"), time("2026-10-25T01:30:00Z"))
    }

    @Test
    fun dateTimeUsesTheGivenZone() {
        val text = formatDateTime(Instant.parse("2026-01-01T23:30:00Z"), ZoneId.of("Europe/Madrid"), english)
        assertTrue(text, text.startsWith("January 2, 2026"))
    }
}
