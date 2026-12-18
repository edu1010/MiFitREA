package dev.mifitrea.ui.scale

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.LocalDate

/**
 * Body-composition scale: summary, report of the 25 indicators, trends, records, target, manual
 * entry, settings and guide. Nothing here talks to the scale; the connection is shown as pending.
 *
 * [readings] may mix demo and real data; only the kind chosen by [demo] is listed.
 * [onManual] receives kg and an optional height in cm. It is not a confirmation: the entry counts as
 * saved only when it shows up in [readings].
 */
@Composable
fun ScaleScreen(
    readings: List<ScaleReading>,
    demo: Boolean,
    onDemo: (Boolean) -> Unit,
    onManual: (Double, Double?) -> Unit,
    modifier: Modifier = Modifier,
    onScan: (() -> Unit)? = null,
    manualSaveFailed: Boolean = false,
) {
    val context = LocalContext.current
    val settings: ScaleSettings = remember { PreferencesScaleSettings(context) }
    var unit by remember { mutableStateOf(settings.unit) }
    var goalKg by remember(demo) { mutableStateOf(settings.goalKg(demo)) }

    var stack by rememberSaveable { mutableStateOf(Routes.HOME) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailMetric by rememberSaveable { mutableStateOf(ScaleMetric.WEIGHT.name) }
    var trendMetric by rememberSaveable { mutableStateOf(ScaleMetric.WEIGHT.name) }
    var periodName by rememberSaveable { mutableStateOf(Period.WEEK.name) }
    var anchorText by rememberSaveable { mutableStateOf<String?>(null) }
    var baseline by rememberSaveable { mutableStateOf<String?>(null) }
    var lastDemo by rememberSaveable { mutableStateOf(demo) }

    LaunchedEffect(manualSaveFailed) {
        if (manualSaveFailed) baseline = null
    }

    LaunchedEffect(demo) {
        if (lastDemo != demo) {
            lastDemo = demo
            stack = Routes.HOME
            selectedId = null
            anchorText = null
            baseline = null
        }
    }

    val visible = remember(readings, demo) {
        readings.filter { (it.origin == ScaleOrigin.DEMO) == demo }.sortedBy { it.at }
    }
    val latest = visible.lastOrNull()
    val report = visible.firstOrNull { it.id == selectedId } ?: latest
    val anchor = anchorText?.let(LocalDate::parse) ?: latest?.localDate ?: LocalDate.now()
    val push = { route: String -> stack = Routes.push(stack, route) }
    val back: () -> Unit = { stack = Routes.pop(stack) }
    BackHandler(enabled = Routes.canPop(stack), onBack = back)
    val openReport = { reading: ScaleReading ->
        selectedId = reading.id
        push(Routes.REPORT)
    }
    val onBack = if (Routes.canPop(stack)) back else null

    Column(modifier.fillMaxSize()) {
        when (Routes.top(stack)) {
            Routes.REPORT -> ScaleFrame(stringResource(R.string.scale_title_report), demo, onBack) {
                if (report == null) noReadingsItem() else reportItems(report, unit) { metric ->
                    detailMetric = metric.name
                    push(Routes.METRIC)
                }
            }
            Routes.METRIC -> {
                val metric = ScaleMetric.valueOf(detailMetric)
                ScaleFrame(metricName(metric), demo, onBack) {
                    if (report == null) noReadingsItem() else metricItems(metric, report, visible, unit)
                }
            }
            Routes.TRENDS -> ScaleFrame(stringResource(R.string.scale_title_trends), demo, onBack) {
                trendItems(
                    readings = visible,
                    unit = unit,
                    period = Period.valueOf(periodName),
                    anchor = anchor,
                    metric = ScaleMetric.valueOf(trendMetric),
                    onPeriod = { periodName = it.name },
                    onAnchor = { anchorText = it.toString() },
                    onMetric = { trendMetric = it.name },
                    onOpenReading = openReport,
                    onAll = { push(Routes.RECORDS) },
                )
            }
            Routes.RECORDS -> ScaleFrame(stringResource(R.string.scale_title_records), demo, onBack) {
                if (visible.isEmpty()) noReadingsItem() else recordItems(visible, unit, "all", openReport)
            }
            Routes.MANUAL -> ScaleFrame(stringResource(R.string.scale_title_manual), demo, onBack) {
                manualItems(visible, unit, demo, baseline, onSubmit = { kg, cm ->
                    baseline = visible.filter { it.origin == ScaleOrigin.MANUAL }.joinToString("\n") { it.id }
                    onManual(kg, cm)
                }, onOpen = openReport)
            }
            Routes.GOAL -> ScaleFrame(stringResource(R.string.scale_title_goal), demo, onBack) {
                goalItems(visible, unit, goalKg) {
                    goalKg = it
                    settings.setGoalKg(demo, it)
                }
            }
            Routes.SETTINGS -> ScaleFrame(stringResource(R.string.scale_title_settings), demo, onBack) {
                settingsItems(unit, demo, onDemo) {
                    unit = it
                    settings.unit = it
                }
            }
            Routes.GUIDE -> ScaleFrame(stringResource(R.string.scale_title_guide), demo, onBack) { guideItems() }
            else -> ScaleFrame(stringResource(R.string.scale_title_home), demo, null) {
                homeItems(visible, unit, demo, onDemo, openReport, push, onScan)
            }
        }
    }
}

private fun LazyListScope.noReadingsItem() {
    item(key = "no-readings") {
        ScaleCard(stringResource(R.string.scale_empty_title)) {
            Text(stringResource(R.string.scale_empty_body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---- Home: connection, latest weighing, trend and functions (H01, H02, H16, F51–F53) ----

private fun LazyListScope.homeItems(
    readings: List<ScaleReading>,
    unit: WeightUnit,
    demo: Boolean,
    onDemo: (Boolean) -> Unit,
    onOpenReading: (ScaleReading) -> Unit,
    push: (String) -> Unit,
    onScan: (() -> Unit)?,
) {
    item(key = "connection") {
        ScaleCard(stringResource(R.string.scale_device_title)) {
            if (onScan != null && !demo) {
                Text(stringResource(R.string.scan_intro), style = MaterialTheme.typography.bodyMedium)
                ActionButton(R.string.scan_title, onClick = onScan)
            } else {
                Text(stringResource(R.string.scale_connection_pending), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.scale_connection_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    item(key = "demo-switch") {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = demo, role = Role.Switch, onValueChange = onDemo),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.scale_demo_switch), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.scale_demo_switch_body), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = demo, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
        }
    }
    val latest = readings.lastOrNull()
    if (latest == null) {
        noReadingsItem()
    } else {
        item(key = "latest") { LatestWeight(readings, latest, unit, onOpenReading) }
        item(key = "home-trend") {
            ScaleCard(stringResource(R.string.scale_weight_trend)) {
                val range = latest.localDate.minusDays(29)..latest.localDate
                val points = series(readingsIn(readings, range), ScaleMetric.WEIGHT)
                val (from, to) = axisDomain(range, latest.zone)
                TrendPanel(ScaleMetric.WEIGHT, points, from, to, latest.zone, unit)
            }
        }
    }
    item(key = "actions") {
        ScaleCard(stringResource(R.string.scale_functions)) {
            ActionButton(R.string.scale_open_report, enabled = latest != null) { push(Routes.REPORT) }
            ActionButton(R.string.scale_open_trends, enabled = latest != null) { push(Routes.TRENDS) }
            ActionButton(R.string.scale_all_records, enabled = latest != null) { push(Routes.RECORDS) }
            ActionButton(R.string.scale_add_manual) { push(Routes.MANUAL) }
            ActionButton(R.string.scale_open_goal) { push(Routes.GOAL) }
            ActionButton(R.string.scale_open_settings) { push(Routes.SETTINGS) }
            ActionButton(R.string.scale_open_guide) { push(Routes.GUIDE) }
        }
    }
    item(key = "modes") {
        ScaleCard(stringResource(R.string.scale_modes_title)) {
            Text(stringResource(R.string.scale_modes_intro), style = MaterialTheme.typography.bodyMedium)
            listOf(
                R.string.scale_mode_measure to R.string.scale_mode_measure_body,
                R.string.scale_mode_baby to R.string.scale_mode_baby_body,
                R.string.scale_mode_balance to R.string.scale_mode_balance_body,
                R.string.scale_mode_visitors to R.string.scale_mode_visitors_body,
                R.string.scale_mode_offline to R.string.scale_mode_offline_body,
            ).forEach { (title, body) ->
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(body), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    item(key = "parity-extras") { ParityScaleExtras() }
}

@Composable
private fun ActionButton(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label))
    }
}

/** Last weighing, difference with the previous one and the suggestion, each with its date. */
@Composable
private fun LatestWeight(
    readings: List<ScaleReading>,
    latest: ScaleReading,
    unit: WeightUnit,
    onOpen: (ScaleReading) -> Unit,
) {
    val locale = scaleLocale()
    val previous = readings.getOrNull(readings.size - 2)
    ScaleCard(stringResource(R.string.scale_latest_title)) {
        Text(
            valueTextOf(ScaleMetric.WEIGHT, latest.weightKg(), unit),
            style = MaterialTheme.typography.displaySmall,
        )
        Text(
            "${formatDateTime(latest.at, latest.zone, locale)} · ${originName(latest.origin)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (previous != null) {
            val delta = latest.weightKg() - previous.weightKg()
            val deltaText = formatNumber(ScaleMetric.WEIGHT, delta, unit, locale, signed = true) +
                " " + stringResource(if (unit == WeightUnit.LB) R.string.scale_unit_lb else R.string.scale_unit_kg)
            Text(
                stringResource(
                    R.string.scale_since_previous,
                    deltaText,
                    formatDay(previous.localDate, locale, java.time.format.FormatStyle.MEDIUM),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(stringResource(R.string.scale_no_previous), style = MaterialTheme.typography.bodyMedium)
        }
        latest.values[ScaleMetric.BMI]?.let {
            LabelValue(metricName(ScaleMetric.BMI), valueTextOf(ScaleMetric.BMI, it, unit))
        } ?: Text(
            stringResource(R.string.scale_bmi_unavailable),
            style = MaterialTheme.typography.bodySmall,
        )
        val standard = latest.values[ScaleMetric.STANDARD_WEIGHT]
        LabelValue(
            label = metricName(ScaleMetric.STANDARD_WEIGHT),
            value = standard?.let { valueTextOf(ScaleMetric.STANDARD_WEIGHT, it, unit) }
                ?: stringResource(R.string.scale_not_available),
            note = if (standard != null) stringResource(R.string.scale_suggestion_source, originName(latest.origin)) else null,
        )
        OutlinedButton(onClick = { onOpen(latest) }) { Text(stringResource(R.string.scale_open_report)) }
    }
}

// ---- Manual entry (F52, F53) ----

private fun LazyListScope.manualItems(
    readings: List<ScaleReading>,
    unit: WeightUnit,
    demo: Boolean,
    baseline: String?,
    onSubmit: (Double, Double?) -> Unit,
    onOpen: (ScaleReading) -> Unit,
) {
    item(key = "manual-form") {
        var weight by rememberSaveable { mutableStateOf("") }
        var height by rememberSaveable { mutableStateOf("") }
        var errors by remember { mutableStateOf<Set<InputError>>(emptySet()) }
        val manual = readings.filter { it.origin == ScaleOrigin.MANUAL }
        val old = baseline?.split("\n").orEmpty().toSet()
        val confirmed = if (baseline != null) manual.firstOrNull { it.id !in old } else null
        ScaleCard(stringResource(R.string.scale_manual_title)) {
            Text(stringResource(R.string.scale_manual_intro), style = MaterialTheme.typography.bodyMedium)
            if (demo) {
                Text(stringResource(R.string.scale_manual_demo_blocked), style = MaterialTheme.typography.titleSmall)
            }
            val unitName = stringResource(if (unit == WeightUnit.LB) R.string.scale_unit_lb else R.string.scale_unit_kg)
            OutlinedTextField(
                value = weight,
                onValueChange = { weight = it },
                label = { Text(stringResource(R.string.scale_manual_weight, unitName)) },
                isError = errors.any { it.name.startsWith("WEIGHT") },
                supportingText = {
                    val message = errors.firstOrNull { it.name.startsWith("WEIGHT") }?.let { inputMessage(it, unit) }
                    if (message != null) Text(message)
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                enabled = !demo,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = height,
                onValueChange = { height = it },
                label = { Text(stringResource(R.string.scale_manual_height)) },
                isError = errors.any { it.name.startsWith("HEIGHT") },
                supportingText = {
                    val message = errors.firstOrNull { it.name.startsWith("HEIGHT") }?.let { inputMessage(it, unit) }
                    Text(message ?: stringResource(R.string.scale_manual_height_help))
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                enabled = !demo,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = !demo,
                onClick = {
                    when (val result = validateManual(weight, height, unit)) {
                        is ManualInput.Invalid -> errors = result.errors
                        is ManualInput.Valid -> {
                            errors = emptySet()
                            weight = ""
                            height = ""
                            onSubmit(result.kg, result.heightCm)
                        }
                    }
                },
            ) { Text(stringResource(R.string.scale_manual_save)) }
            // Success is only claimed once the new reading is part of the list.
            if (baseline != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    if (confirmed is ScaleReading) {
                        Text(stringResource(R.string.scale_manual_saved), style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = { onOpen(confirmed) }) {
                            Text(stringResource(R.string.scale_manual_view))
                        }
                    } else {
                        Text(stringResource(R.string.scale_manual_waiting), style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.scale_manual_waiting_body), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun inputMessage(error: InputError, unit: WeightUnit): String = when (error) {
    InputError.WEIGHT_EMPTY -> stringResource(R.string.scale_error_weight_empty)
    InputError.WEIGHT_NOT_A_NUMBER -> stringResource(R.string.scale_error_number)
    InputError.WEIGHT_RANGE -> {
        val locale = scaleLocale()
        val low = formatNumber(ScaleMetric.WEIGHT, MinKg, unit, locale)
        val high = formatNumber(ScaleMetric.WEIGHT, MaxKg, unit, locale)
        stringResource(
            R.string.scale_error_weight_range,
            low,
            high,
            stringResource(if (unit == WeightUnit.LB) R.string.scale_unit_lb else R.string.scale_unit_kg),
        )
    }
    InputError.HEIGHT_NOT_A_NUMBER -> stringResource(R.string.scale_error_number)
    InputError.HEIGHT_RANGE -> stringResource(R.string.scale_error_height_range, MinCm.toInt(), MaxCm.toInt())
}

// ---- Target ----

private fun LazyListScope.goalItems(
    readings: List<ScaleReading>,
    unit: WeightUnit,
    goalKg: Double?,
    onGoal: (Double?) -> Unit,
) {
    item(key = "goal") {
        var text by rememberSaveable { mutableStateOf("") }
        var invalid by remember { mutableStateOf(false) }
        val locale = scaleLocale()
        val unitName = stringResource(if (unit == WeightUnit.LB) R.string.scale_unit_lb else R.string.scale_unit_kg)
        ScaleCard(stringResource(R.string.scale_goal_title)) {
            Text(
                if (goalKg == null) {
                    stringResource(R.string.scale_goal_none)
                } else {
                    stringResource(R.string.scale_goal_current, valueTextOf(ScaleMetric.WEIGHT, goalKg, unit))
                },
                style = MaterialTheme.typography.titleSmall,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.scale_goal_field, unitName)) },
                isError = invalid,
                supportingText = { if (invalid) Text(stringResource(R.string.scale_error_goal)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val kg = validateGoal(text, unit)
                    invalid = kg == null
                    if (kg != null) {
                        onGoal(kg)
                        text = ""
                    }
                }) { Text(stringResource(R.string.scale_goal_save)) }
                if (goalKg != null) {
                    TextButton(onClick = { onGoal(null) }) { Text(stringResource(R.string.scale_goal_remove)) }
                }
            }
            Text(stringResource(R.string.scale_goal_note), style = MaterialTheme.typography.bodySmall)
        }
        val first = readings.firstOrNull()
        val last = readings.lastOrNull()
        if (goalKg != null && first != null && last != null) {
            val progress = goalProgress(first.weightKg(), last.weightKg(), goalKg)
            Column(Modifier.padding(top = 12.dp)) {
                ScaleCard(stringResource(R.string.scale_goal_progress)) {
                    Text(
                        if (progress.reached) {
                            stringResource(R.string.scale_goal_reached)
                        } else {
                            stringResource(
                                R.string.scale_goal_remaining,
                                formatNumber(ScaleMetric.WEIGHT, progress.remainingKg, unit, locale) + " " + unitName,
                            )
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        stringResource(
                            R.string.scale_goal_from,
                            valueTextOf(ScaleMetric.WEIGHT, first.weightKg(), unit),
                            formatDay(first.localDate, locale, java.time.format.FormatStyle.MEDIUM),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        if (last != null) {
            val suggestions = listOf(
                ScaleMetric.STANDARD_WEIGHT, ScaleMetric.WEIGHT_ADJUSTMENT,
                ScaleMetric.MUSCLE_ADJUSTMENT, ScaleMetric.FAT_ADJUSTMENT,
            ).filter { it in last.values }
            if (suggestions.isNotEmpty()) {
                Column(Modifier.padding(top = 12.dp)) {
                    ScaleCard(stringResource(R.string.scale_group_suggestions)) {
                        Text(stringResource(R.string.scale_suggestions_note), style = MaterialTheme.typography.bodySmall)
                        suggestions.forEach {
                            LabelValue(metricName(it), valueTextOf(it, last.values.getValue(it), unit))
                        }
                    }
                }
            }
        }
    }
}

// ---- Settings (H17, H18) ----

private fun LazyListScope.settingsItems(
    unit: WeightUnit,
    demo: Boolean,
    onDemo: (Boolean) -> Unit,
    onUnit: (WeightUnit) -> Unit,
) {
    item(key = "settings") {
        var dialog by rememberSaveable { mutableStateOf(false) }
        var choice by rememberSaveable { mutableStateOf(unit.name) }
        ScaleCard(stringResource(R.string.scale_settings_title)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) {
                        choice = unit.name
                        dialog = true
                    }
                    .padding(vertical = 4.dp)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(stringResource(R.string.scale_unit_setting), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(if (unit == WeightUnit.LB) R.string.scale_unit_lb_name else R.string.scale_unit_kg_name),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            LabelValue(stringResource(R.string.scale_setting_users), stringResource(R.string.scale_setting_users_value))
            LabelValue(stringResource(R.string.scale_setting_pulse), stringResource(R.string.scale_setting_pulse_value))
            LabelValue(stringResource(R.string.scale_setting_firmware), stringResource(R.string.scale_setting_firmware_value))
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = demo, role = Role.Switch, onValueChange = onDemo),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.scale_demo_switch), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(checked = demo, onCheckedChange = null)
            }
        }
        if (dialog) {
            AlertDialog(
                onDismissRequest = { dialog = false },
                title = { Text(stringResource(R.string.scale_unit_dialog_title)) },
                text = {
                    Column {
                        WeightUnit.entries.forEach { entry ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(selected = choice == entry.name, role = Role.RadioButton) {
                                        choice = entry.name
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = choice == entry.name, onClick = null)
                                Text(
                                    stringResource(
                                        if (entry == WeightUnit.LB) R.string.scale_unit_lb_name else R.string.scale_unit_kg_name,
                                    ),
                                    modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 12.dp),
                                )
                            }
                        }
                        Text(stringResource(R.string.scale_unit_dialog_note), style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        onUnit(WeightUnit.valueOf(choice))
                        dialog = false
                    }) { Text(stringResource(R.string.scale_confirm)) }
                },
                dismissButton = { TextButton(onClick = { dialog = false }) { Text(stringResource(R.string.scale_cancel)) } },
            )
        }
    }
}

// ---- Guide (H19–H21) ----

private val Faq = listOf(
    R.string.scale_faq_measure_q to R.string.scale_faq_measure_a,
    R.string.scale_faq_history_q to R.string.scale_faq_history_a,
    R.string.scale_faq_unclaimed_q to R.string.scale_faq_unclaimed_a,
    R.string.scale_faq_connect_q to R.string.scale_faq_connect_a,
    R.string.scale_faq_previous_q to R.string.scale_faq_previous_a,
    R.string.scale_faq_diagnose_q to R.string.scale_faq_diagnose_a,
)

private fun LazyListScope.guideItems() {
    item(key = "guide") {
        var open by rememberSaveable { mutableStateOf("") }
        ScaleCard(stringResource(R.string.scale_guide_title)) {
            Text(stringResource(R.string.scale_guide_intro), style = MaterialTheme.typography.bodyMedium)
            Faq.forEachIndexed { index, (question, answer) ->
                val expanded = index.toString() in open.split(",")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            val set = open.split(",").filter { it.isNotEmpty() }.toMutableSet()
                            if (!set.add(index.toString())) set.remove(index.toString())
                            open = set.joinToString(",")
                        }
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(stringResource(question), style = MaterialTheme.typography.titleSmall)
                    if (expanded) Text(stringResource(answer), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
