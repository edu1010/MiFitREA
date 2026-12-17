package dev.mifitrea.ui.workouts

import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToLong

/** Hours, minutes and seconds use the same symbols in Spanish and English. */
internal fun formatDuration(duration: Duration): String {
    val total = duration.seconds.coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return buildList {
        if (hours > 0) add("$hours h")
        if (minutes > 0) add("$minutes min")
        if (seconds > 0 || total == 0L) add("$seconds s")
    }.joinToString(" ")
}

internal fun formatDistance(meters: Double, locale: Locale): String {
    if (meters.roundToLong() < 1000) return "${formatWhole(meters, locale)} m"
    val number = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return "${number.format(meters / 1000)} km"
}

internal fun formatWhole(value: Double, locale: Locale): String =
    NumberFormat.getIntegerInstance(locale).format(value.roundToLong())

/** Minutes and seconds; the unit is added by a string resource. */
internal fun formatPace(secondsPerKm: Long): String =
    "${secondsPerKm / 60}:${(secondsPerKm % 60).toString().padStart(2, '0')}"

internal fun formatDate(date: LocalDate, locale: Locale): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(date)

internal fun formatTime(instant: Instant, zone: ZoneId, locale: Locale): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(locale)
        .format(instant.atZone(zone))

/** Date and time in [zone]. */
internal fun formatDateTime(instant: Instant, zone: ZoneId, locale: Locale): String =
    "${formatDate(instant.atZone(zone).toLocalDate(), locale)}, ${formatTime(instant, zone, locale)}"
