package dev.mifitrea.ui.scale

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun scaleLocale(): Locale = LocalConfiguration.current.locales[0]

internal class UnitLabels(val kg: String, val lb: String, val bpm: String, val kcal: String, val years: String)

@Composable
internal fun unitLabels() = UnitLabels(
    kg = stringResource(R.string.scale_unit_kg),
    lb = stringResource(R.string.scale_unit_lb),
    bpm = stringResource(R.string.scale_unit_bpm),
    kcal = stringResource(R.string.scale_unit_kcal),
    years = stringResource(R.string.scale_unit_years),
)

/** Number plus its unit, as shown to the user. */
internal fun valueText(
    metric: ScaleMetric,
    value: Double,
    unit: WeightUnit,
    locale: Locale,
    labels: UnitLabels,
): String {
    val number = formatNumber(metric, value, unit, locale)
    return when (metric.info.kind) {
        Kind.MASS, Kind.SIGNED_MASS -> "$number ${if (unit == WeightUnit.LB) labels.lb else labels.kg}"
        Kind.PERCENT -> "$number %"
        Kind.BPM -> "$number ${labels.bpm}"
        Kind.KCAL -> "$number ${labels.kcal}"
        Kind.YEARS -> "$number ${labels.years}"
        Kind.INDEX -> "$number kg/m²"
        else -> number
    }
}

@Composable
internal fun valueTextOf(metric: ScaleMetric, value: Double, unit: WeightUnit): String =
    valueText(metric, value, unit, scaleLocale(), unitLabels())

@Composable
internal fun metricName(metric: ScaleMetric): String = stringResource(
    when (metric) {
        ScaleMetric.WEIGHT -> R.string.scale_metric_weight
        ScaleMetric.HEART_RATE -> R.string.scale_metric_heart_rate
        ScaleMetric.BMI -> R.string.scale_metric_bmi
        ScaleMetric.SCORE -> R.string.scale_metric_score
        ScaleMetric.WATER_MASS -> R.string.scale_metric_water_mass
        ScaleMetric.WATER_PERCENT -> R.string.scale_metric_water_percent
        ScaleMetric.FAT_PERCENT -> R.string.scale_metric_fat_percent
        ScaleMetric.FAT_MASS -> R.string.scale_metric_fat_mass
        ScaleMetric.PROTEIN_MASS -> R.string.scale_metric_protein_mass
        ScaleMetric.PROTEIN_PERCENT -> R.string.scale_metric_protein_percent
        ScaleMetric.MUSCLE_MASS -> R.string.scale_metric_muscle_mass
        ScaleMetric.MUSCLE_PERCENT -> R.string.scale_metric_muscle_percent
        ScaleMetric.BONE_MASS -> R.string.scale_metric_bone_mass
        ScaleMetric.BONE_PERCENT -> R.string.scale_metric_bone_percent
        ScaleMetric.VISCERAL_FAT -> R.string.scale_metric_visceral_fat
        ScaleMetric.BMR -> R.string.scale_metric_bmr
        ScaleMetric.LEAN_MASS -> R.string.scale_metric_lean_mass
        ScaleMetric.BODY_TYPE -> R.string.scale_metric_body_type
        ScaleMetric.WAIST_HIP_RATIO -> R.string.scale_metric_waist_hip_ratio
        ScaleMetric.BODY_AGE -> R.string.scale_metric_body_age
        ScaleMetric.SKELETAL_MUSCLE -> R.string.scale_metric_skeletal_muscle
        ScaleMetric.WEIGHT_ADJUSTMENT -> R.string.scale_metric_weight_adjustment
        ScaleMetric.MUSCLE_ADJUSTMENT -> R.string.scale_metric_muscle_adjustment
        ScaleMetric.FAT_ADJUSTMENT -> R.string.scale_metric_fat_adjustment
        ScaleMetric.STANDARD_WEIGHT -> R.string.scale_metric_standard_weight
    },
)

@Composable
internal fun metricAbout(metric: ScaleMetric): String = stringResource(
    when (metric) {
        ScaleMetric.WEIGHT -> R.string.scale_about_weight
        ScaleMetric.HEART_RATE -> R.string.scale_about_heart_rate
        ScaleMetric.BMI -> R.string.scale_about_bmi
        ScaleMetric.SCORE -> R.string.scale_about_score
        ScaleMetric.WATER_MASS -> R.string.scale_about_water_mass
        ScaleMetric.WATER_PERCENT -> R.string.scale_about_water_percent
        ScaleMetric.FAT_PERCENT -> R.string.scale_about_fat_percent
        ScaleMetric.FAT_MASS -> R.string.scale_about_fat_mass
        ScaleMetric.PROTEIN_MASS -> R.string.scale_about_protein_mass
        ScaleMetric.PROTEIN_PERCENT -> R.string.scale_about_protein_percent
        ScaleMetric.MUSCLE_MASS -> R.string.scale_about_muscle_mass
        ScaleMetric.MUSCLE_PERCENT -> R.string.scale_about_muscle_percent
        ScaleMetric.BONE_MASS -> R.string.scale_about_bone_mass
        ScaleMetric.BONE_PERCENT -> R.string.scale_about_bone_percent
        ScaleMetric.VISCERAL_FAT -> R.string.scale_about_visceral_fat
        ScaleMetric.BMR -> R.string.scale_about_bmr
        ScaleMetric.LEAN_MASS -> R.string.scale_about_lean_mass
        ScaleMetric.BODY_TYPE -> R.string.scale_about_body_type
        ScaleMetric.WAIST_HIP_RATIO -> R.string.scale_about_waist_hip_ratio
        ScaleMetric.BODY_AGE -> R.string.scale_about_body_age
        ScaleMetric.SKELETAL_MUSCLE -> R.string.scale_about_skeletal_muscle
        ScaleMetric.WEIGHT_ADJUSTMENT -> R.string.scale_about_weight_adjustment
        ScaleMetric.MUSCLE_ADJUSTMENT -> R.string.scale_about_muscle_adjustment
        ScaleMetric.FAT_ADJUSTMENT -> R.string.scale_about_fat_adjustment
        ScaleMetric.STANDARD_WEIGHT -> R.string.scale_about_standard_weight
    },
)

@Composable
internal fun originName(origin: ScaleOrigin): String = stringResource(
    when (origin) {
        ScaleOrigin.DEVICE -> R.string.scale_origin_device
        ScaleOrigin.MANUAL -> R.string.scale_origin_manual
        ScaleOrigin.IMPORTED -> R.string.scale_origin_imported
        ScaleOrigin.DEMO -> R.string.scale_origin_demo
    },
)

internal fun formatDay(date: java.time.LocalDate, locale: Locale, style: FormatStyle = FormatStyle.LONG): String =
    DateTimeFormatter.ofLocalizedDate(style).withLocale(locale).format(date)

internal fun formatClockTime(at: Instant, zone: ZoneId, locale: Locale): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at.atZone(zone))

internal fun formatDateTime(at: Instant, zone: ZoneId, locale: Locale): String =
    "${formatDay(at.atZone(zone).toLocalDate(), locale, FormatStyle.MEDIUM)}, ${formatClockTime(at, zone, locale)}"

// ---- Shared layout ----

/**
 * One screen: its own title row, the DEMO strip when [demo] and a scrolling list. System bars and
 * the bottom navigation belong to the container.
 */
@Composable
internal fun ScaleFrame(
    title: String,
    demo: Boolean,
    onBack: (() -> Unit)?,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.scale_back)) }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .padding(horizontal = if (onBack == null) 8.dp else 4.dp)
                    .semantics { heading() },
            )
        }
        if (demo) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.scale_demo_strip),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun ScaleCard(title: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            content()
        }
    }
}

/** Label over value, read as one item. */
@Composable
internal fun LabelValue(label: String, value: String, modifier: Modifier = Modifier, note: String? = null) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
        if (note != null) {
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun ScaleReading.weightKg(): Double = values.getValue(ScaleMetric.WEIGHT)
