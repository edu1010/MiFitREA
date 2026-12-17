package dev.mifitrea.ui.charts

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** What a clock time needs in order to be unambiguous within one time span. */
internal data class ClockStyle(val showDate: Boolean = false, val showOffset: Boolean = false)

/**
 * The date is needed when the span touches two local days. The offset is needed when the clocks
 * change inside the span or one of its ends falls in a repeated hour.
 */
internal fun clockStyle(zone: ZoneId, from: Instant, to: Instant): ClockStyle {
    val start = from.atZone(zone)
    val end = to.atZone(zone)
    val rules = zone.rules
    val transition = rules.nextTransition(from)
    return ClockStyle(
        showDate = start.toLocalDate() != end.toLocalDate(),
        showOffset = transition != null && !transition.instant.isAfter(to) ||
            rules.getValidOffsets(start.toLocalDateTime()).size > 1 ||
            rules.getValidOffsets(end.toLocalDateTime()).size > 1,
    )
}

internal fun offsetText(offset: ZoneOffset): String =
    "UTC" + if (offset == ZoneOffset.UTC) "+00:00" else offset.id

internal fun formatClock(instant: Instant, zone: ZoneId, locale: Locale, style: ClockStyle): String {
    val moment = instant.atZone(zone)
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(moment)
    val dated = if (style.showDate) {
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        "${date.format(moment)}, $time"
    } else {
        time
    }
    return if (style.showOffset) "$dated (${offsetText(moment.offset)})" else dated
}
