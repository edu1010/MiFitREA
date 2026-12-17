package dev.mifitrea.ui.charts

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.mifitrea.R
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun chartLocale(): Locale = LocalConfiguration.current.locales[0]

/** Clock time in the zone recorded with the session, formatted for the interface language. */
@Composable
internal fun rememberClockFormat(zoneId: ZoneId, style: ClockStyle = ClockStyle()): (Long) -> String {
    val locale = chartLocale()
    return remember(zoneId, locale, style) {
        val format: (Long) -> String = {
            formatClock(Instant.ofEpochMilli(it), zoneId, locale, style)
        }
        format
    }
}

/** Long series would freeze the screen and be tiring to listen to. */
private const val MaxDetailLines = 50

/** Collapsible text version of a chart, one line per item. */
@Composable
internal fun ChartDetails(lines: List<String>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }) {
            Text(
                stringResource(
                    if (expanded) R.string.chart_details_hide else R.string.chart_details_show,
                ),
            )
        }
        if (expanded) {
            lines.take(MaxDetailLines).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            val hidden = lines.size - MaxDetailLines
            if (hidden > 0) {
                Text(
                    text = pluralStringResource(R.plurals.chart_details_more, hidden, hidden),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
