package dev.mifitrea.ui.workouts

import java.time.Duration

private val AxisMinutes = longArrayOf(2, 4, 6, 10, 20, 30, 40, 50, 60, 90, 120, 180, 240, 360, 480, 720)
private const val MinutesPerDay = 1440L

/**
 * Upper end of the duration axis: a round, even number of minutes not below [longest], so that
 * its half is a whole number too. Null when there is nothing above zero to measure.
 */
internal fun activityAxis(longest: Duration?): Duration? {
    if (longest == null || longest.isZero || longest.isNegative) return null
    val minutes = (longest.seconds + 59) / 60
    val top = AxisMinutes.firstOrNull { it >= minutes }
        ?: ((minutes + MinutesPerDay - 1) / MinutesPerDay * MinutesPerDay)
    return Duration.ofMinutes(top)
}

/**
 * Bar height in pixels on an axis [room] pixels tall that ends at [axis]. A recorded zero has no
 * bar; anything above zero is at least [minimum] tall so that it can be seen.
 */
internal fun barHeight(value: Duration?, axis: Duration?, room: Float, minimum: Float): Float {
    if (value == null || axis == null || value.isZero || value.isNegative) return 0f
    return (value.toMillis().toFloat() / axis.toMillis() * room).coerceIn(minimum, room)
}

private val DaySteps = intArrayOf(1, 2, 5, 7, 10, 15)

/**
 * Days of the month to label under bars [slot] pixels wide so that labels [labelWidth] pixels wide
 * keep [gap] between them. The first day is always there, and the last one whenever it fits.
 */
internal fun dayTicks(days: Int, slot: Float, labelWidth: Float, gap: Float): List<Int> {
    if (days <= 0) return emptyList()
    val width = slot * days
    // Centre of a label, kept inside the axis.
    fun centre(day: Int): Float =
        ((day - 0.5f) * slot).coerceIn(labelWidth / 2, maxOf(labelWidth / 2, width - labelWidth / 2))
    fun apart(a: Int, b: Int): Boolean = centre(b) - centre(a) >= labelWidth + gap

    val step = DaySteps.firstOrNull { it * slot >= labelWidth + gap } ?: days
    val ticks = mutableListOf(1)
    for (day in 1 + step..days step step) {
        if (apart(ticks.last(), day)) ticks.add(day)
    }
    if (ticks.last() != days) {
        while (ticks.size > 1 && !apart(ticks.last(), days)) ticks.removeAt(ticks.lastIndex)
        if (apart(ticks.last(), days)) ticks.add(days)
    }
    return ticks
}
