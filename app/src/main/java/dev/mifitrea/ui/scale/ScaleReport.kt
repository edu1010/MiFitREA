package dev.mifitrea.ui.scale

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListScope
import dev.mifitrea.R
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleReading

/** The 25 indicators of one weighing, in the sections of the manufacturer's report (H03–H06). */
internal fun LazyListScope.reportItems(
    reading: ScaleReading,
    unit: WeightUnit,
    onMetric: (ScaleMetric) -> Unit,
) {
    item(key = "report-head") { ReportHeader(reading) }
    val groups = listOf(
        Group.MAIN to R.string.scale_group_main,
        Group.COMPOSITION to R.string.scale_group_composition,
        Group.OTHER to R.string.scale_group_other,
        Group.SUGGESTIONS to R.string.scale_group_suggestions,
    )
    for ((group, title) in groups) {
        item(key = "group-$group") {
            ScaleCard(stringResource(title)) {
                if (group == Group.COMPOSITION) CompositionVisual(reading, unit)
                if (group == Group.SUGGESTIONS) {
                    Text(stringResource(R.string.scale_suggestions_note), style = MaterialTheme.typography.bodySmall)
                }
                val rows = ReportMetrics.filter { it.group == group }
                rows.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider()
                    IndicatorRow(row.metric, reading, unit, onMetric)
                }
            }
        }
    }
}

@Composable
private fun ReportHeader(reading: ScaleReading) {
    val locale = scaleLocale()
    ScaleCard(null) {
        Text(
            formatDateTime(reading.at, reading.zone, locale),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(originName(reading.origin), style = MaterialTheme.typography.labelLarge)
        val count = indicatorCount(reading)
        Text(stringResource(R.string.scale_report_count, count, ReportMetrics.size), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.scale_report_disclaimer), style = MaterialTheme.typography.bodySmall)
    }
}

/** One indicator: name, value or "not available", and whether the app worked it out. */
@Composable
private fun IndicatorRow(metric: ScaleMetric, reading: ScaleReading, unit: WeightUnit, onOpen: (ScaleMetric) -> Unit) {
    val value = indicatorText(metric, reading, unit)
    val calculated = metric in reading.calculated
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onOpen(metric) }
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(metricName(metric), style = MaterialTheme.typography.bodyLarge)
            if (calculated && value != null) {
                Text(
                    stringResource(R.string.scale_calculated),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = value ?: stringResource(R.string.scale_not_available),
            style = if (value == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
internal fun indicatorText(metric: ScaleMetric, reading: ScaleReading, unit: WeightUnit): String? =
    if (metric == ScaleMetric.BODY_TYPE) {
        reading.bodyType
    } else {
        reading.values[metric]?.let { valueTextOf(metric, it, unit) }
    }

/**
 * Percent indicators on a common 0–100 scale, and fat against lean mass when both are present.
 * The bars are independent: water overlaps muscle, so nothing is stacked into a total.
 */
@Composable
private fun CompositionVisual(reading: ScaleReading, unit: WeightUnit) {
    val percents = listOf(
        ScaleMetric.FAT_PERCENT, ScaleMetric.MUSCLE_PERCENT, ScaleMetric.WATER_PERCENT,
        ScaleMetric.PROTEIN_PERCENT, ScaleMetric.BONE_PERCENT,
    ).filter { it in reading.values }
    val fat = reading.values[ScaleMetric.FAT_MASS]
    val lean = reading.values[ScaleMetric.LEAN_MASS]
    if (percents.isEmpty() && (fat == null || lean == null)) {
        Text(stringResource(R.string.scale_composition_none), style = MaterialTheme.typography.bodyMedium)
        return
    }
    if (fat != null && lean != null && fat > 0 && lean > 0) {
        val fatText = valueTextOf(ScaleMetric.FAT_MASS, fat, unit)
        val leanText = valueTextOf(ScaleMetric.LEAN_MASS, lean, unit)
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.scale_composition_fat_lean), style = MaterialTheme.typography.labelLarge)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clearAndSetSemantics {},
            ) {
                Box(Modifier.weight(fat.toFloat()).fillMaxHeight().background(MaterialTheme.colorScheme.tertiary))
                Box(Modifier.weight(lean.toFloat()).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
            }
            Text(
                stringResource(R.string.scale_composition_fat_lean_values, fatText, leanText),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    percents.forEach { metric ->
        val percent = reading.values.getValue(metric)
        val text = valueTextOf(metric, percent, unit)
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(metricName(metric), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(text, style = MaterialTheme.typography.labelLarge)
            }
            PercentBar((percent / 100.0).toFloat())
        }
    }
    Text(stringResource(R.string.scale_composition_note), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PercentBar(fraction: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clearAndSetSemantics {},
    ) {
        if (fraction > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceAtMost(1f))
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

// ---- Detail of one indicator (H07, H08) ----

internal fun LazyListScope.metricItems(
    metric: ScaleMetric,
    reading: ScaleReading,
    all: List<ScaleReading>,
    unit: WeightUnit,
) {
    item(key = "metric-value") {
        ScaleCard(null) {
            val value = indicatorText(metric, reading, unit)
            LabelValue(
                label = metricName(metric),
                value = value ?: stringResource(R.string.scale_not_available),
                note = if (metric in reading.calculated && value != null) stringResource(R.string.scale_calculated) else null,
            )
            Text(metricAbout(metric), style = MaterialTheme.typography.bodyMedium)
        }
    }
    val bmi = reading.values[ScaleMetric.BMI]
    if (metric == ScaleMetric.BMI && bmi != null) {
        item(key = "metric-bmi") { BmiScale(bmi) }
    }
    if (metric == ScaleMetric.FAT_PERCENT) {
        item(key = "metric-fat") {
            ScaleCard(stringResource(R.string.scale_fat_bands_title)) {
                Text(stringResource(R.string.scale_fat_bands_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (metric != ScaleMetric.BODY_TYPE) {
        val points = series(all, metric)
        item(key = "metric-trend") {
            ScaleCard(stringResource(R.string.scale_trend_title)) {
                if (points.isEmpty()) {
                    Text(stringResource(R.string.scale_trend_none), style = MaterialTheme.typography.bodyMedium)
                } else {
                    val zone = points.last().reading.zone
                    val from = points.first().at
                    val to = points.last().at
                    TrendPanel(metric, points, from, to.plusSeconds(1), zone, unit)
                }
            }
        }
    }
}

/** Adult classification by BMI with a marker; the band is also written out. */
@Composable
private fun BmiScale(bmi: Double) {
    val band = bmiBand(bmi)
    val colors = listOf(
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.errorContainer,
    )
    val marker = MaterialTheme.colorScheme.onSurface
    val bandName = stringResource(bandLabel(band))
    val position = bmiPosition(bmi)
    ScaleCard(stringResource(R.string.scale_bmi_title)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clearAndSetSemantics {},
        ) {
            val limits = listOf(15.0) + BmiLimits + listOf(40.0)
            for (i in 0 until 4) {
                val x0 = ((limits[i] - 15.0) / 25.0 * size.width).toFloat()
                val x1 = ((limits[i + 1] - 15.0) / 25.0 * size.width).toFloat()
                drawRect(colors[i], Offset(x0, 6.dp.toPx()), Size(x1 - x0 - 2.dp.toPx(), 16.dp.toPx()))
            }
            val x = position * size.width
            drawRect(marker, Offset(x - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
        }
        Text(
            stringResource(R.string.scale_bmi_current, bandName),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { stateDescription = bandName },
        )
        BmiBand.entries.forEach { entry ->
            Text(
                stringResource(bandRange(entry)),
                style = if (entry == band) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            )
        }
        Text(stringResource(R.string.scale_bmi_note), style = MaterialTheme.typography.bodySmall)
    }
}

private fun bandLabel(band: BmiBand): Int = when (band) {
    BmiBand.LOW -> R.string.scale_bmi_low
    BmiBand.NORMAL -> R.string.scale_bmi_normal
    BmiBand.OVERWEIGHT -> R.string.scale_bmi_overweight
    BmiBand.OBESE -> R.string.scale_bmi_obese
}

private fun bandRange(band: BmiBand): Int = when (band) {
    BmiBand.LOW -> R.string.scale_bmi_low_range
    BmiBand.NORMAL -> R.string.scale_bmi_normal_range
    BmiBand.OVERWEIGHT -> R.string.scale_bmi_overweight_range
    BmiBand.OBESE -> R.string.scale_bmi_obese_range
}
