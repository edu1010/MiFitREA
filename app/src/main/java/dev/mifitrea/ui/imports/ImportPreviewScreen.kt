package dev.mifitrea.ui.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.data.healthconnect.HcMetric
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.ImportedWorkout
import dev.mifitrea.data.healthconnect.NoteKind
import dev.mifitrea.data.local.BatchRefusal
import dev.mifitrea.domain.Completeness
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.ui.workouts.currentLocale
import dev.mifitrea.ui.workouts.formatDate
import dev.mifitrea.ui.workouts.formatDistance
import dev.mifitrea.ui.workouts.formatDuration
import dev.mifitrea.ui.workouts.formatTime
import dev.mifitrea.ui.workouts.sportName

/** Below this height, scaled with the font size, the actions scroll with the list instead of being pinned. */
private val PINNED_ACTIONS_MIN_HEIGHT = 480.dp

/**
 * Review of a Health Connect read before anything is saved. It never touches storage or the platform:
 * it only reports the choice through [onConfirm] or [onCancel].
 *
 * Nothing is selected at first. Only validated Mi Fitness workouts without a route can be selected,
 * and [onConfirm] receives only those, never an empty set. A batch with mixed or foreign origins is
 * refused whole: no details and no confirmation.
 *
 * The choice lives in memory only, so no session identifier reaches saved instance state. It starts
 * empty after recreation and for every new [batch] instance, even if it repeats the same keys; callers
 * must therefore keep passing the same instance while the review lasts. While [busy] every control is disabled,
 * cancel included, because a save already under way cannot be promised to write nothing.
 */
@Composable
fun ImportPreviewScreen(
    batch: ImportResult.Completed,
    onConfirm: (Set<SessionKey>) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    val identity = InstanceKey(batch)
    val preview = remember(identity) { previewOf(batch) }
    var chosen by remember(identity) { mutableStateOf(emptySet<SessionKey>()) }
    val eligible = preview.eligible
    val selected = chosen.filterTo(mutableSetOf()) { it in eligible }

    val actions: @Composable () -> Unit = {
        ImportActions(
            refused = preview.refusal != null,
            selected = selected.size,
            eligible = eligible.size,
            busy = busy,
            onConfirm = { if (!busy && selected.isNotEmpty()) onConfirm(selected.toSet()) },
            onCancel = onCancel,
        )
    }

    Surface(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            val pinned = maxHeight >= PINNED_ACTIONS_MIN_HEIGHT * LocalDensity.current.fontScale
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        val refusal = preview.refusal
                        if (refusal != null) {
                            RefusedHeader(refusal)
                        } else {
                            ImportHeader(batch, empty = preview.entries.isEmpty())
                        }
                    }
                    items(preview.entries) { workout ->
                        ImportCard(
                            workout = workout,
                            block = preview.blocks[workout.key],
                            selected = workout.key in selected,
                            enabled = !busy,
                            onToggle = { on -> chosen = if (on) chosen + workout.key else chosen - workout.key },
                        )
                    }
                    if (!pinned) item { actions() }
                }
                if (pinned) Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { actions() }
            }
        }
    }
}

/** Makes [remember] compare by instance: two equal batches are still two different reviews. */
private class InstanceKey(private val value: Any) {
    override fun equals(other: Any?): Boolean = other is InstanceKey && other.value === value
    override fun hashCode(): Int = System.identityHashCode(value)
}

@Composable
private fun ImportTitle() {
    Text(
        text = stringResource(R.string.import_title),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun RefusedHeader(refusal: BatchRefusal) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ImportTitle()
        Text(
            text = stringResource(
                when (refusal) {
                    BatchRefusal.MIXED_ORIGINS -> R.string.import_refused_mixed
                    BatchRefusal.ORIGIN_NOT_ALLOWED -> R.string.import_refused_origin
                },
            ),
            color = MaterialTheme.colorScheme.error,
        )
        Text(stringResource(R.string.import_refused_nothing_saved))
    }
}

@Composable
private fun ImportHeader(batch: ImportResult.Completed, empty: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ImportTitle()
        Text(stringResource(R.string.import_intro))
        Text(stringResource(R.string.import_local_only))
        Text(stringResource(R.string.import_no_coordinates))
        val skipped = batch.skippedOtherOrigins
        if (skipped > 0) Text(pluralStringResource(R.plurals.import_skipped, skipped, skipped))
        val rejected = batch.rejected.size
        if (rejected > 0) Text(pluralStringResource(R.plurals.import_rejected, rejected, rejected))
        if (empty) Text(stringResource(R.string.import_empty), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ImportCard(
    workout: ImportedWorkout,
    block: ImportBlock?,
    selected: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    // Either way the card is read by screen readers as a single item.
    val behaviour = if (block == null) {
        Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle)
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = behaviour.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (block == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(if (selected) R.string.import_selected else R.string.import_not_selected))
                }
            } else {
                Text(
                    text = stringResource(
                        when (block) {
                            ImportBlock.HAS_ROUTE -> R.string.import_blocked_route
                            ImportBlock.UNVALIDATED_ORIGIN -> R.string.import_blocked_origin
                            ImportBlock.INVALID -> R.string.import_blocked_invalid
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            WorkoutSummary(workout)
            // The source name is only asserted for a validated origin; package names are never shown.
            val intermediary = workout.session.source.intermediary
            if (block != ImportBlock.UNVALIDATED_ORIGIN && intermediary != null) {
                Text(
                    text = stringResource(R.string.import_provenance, intermediary),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            WorkoutWarnings(workout)
        }
    }
}

@Composable
private fun WorkoutSummary(workout: ImportedWorkout) {
    val session = workout.session
    val locale = currentLocale()
    val startDay = session.localStart().toLocalDate()
    val endDay = session.localEnd().toLocalDate()
    val startTime = formatTime(session.interval.start, session.zone, locale)
    val endTime = formatTime(session.interval.end, session.zone, locale)

    Text(sportName(session.sport), style = MaterialTheme.typography.titleMedium)
    Text(formatDate(startDay, locale))
    Text(
        if (startDay == endDay) {
            stringResource(R.string.import_time_range, startTime, endTime)
        } else {
            stringResource(R.string.import_time_range_next_day, startTime, formatDate(endDay, locale), endTime)
        },
    )
    Text(stringResource(R.string.import_zone, zoneLabel(session.zone)))
    if (workout.notes.any { it.kind == NoteKind.ZONE_ASSUMED }) {
        Warning(stringResource(R.string.import_zone_assumed, zoneLabel(session.zone)))
    }
    Text(stringResource(R.string.import_elapsed, formatDuration(session.elapsed)))
    session.activeDuration?.let { Text(stringResource(R.string.import_active, formatDuration(it))) }
    val distance = session.totals.distanceM?.let { formatDistance(it, locale) }
        ?: stringResource(R.string.workout_not_available)
    Text(stringResource(R.string.import_distance, distance))
}

/** Fixed, translated sentences derived from the note kinds. No source text or identifiers. */
@Composable
private fun WorkoutWarnings(workout: ImportedWorkout) {
    if (workout.session.completeness == Completeness.PARTIAL) Warning(stringResource(R.string.import_partial))

    val kinds = workout.notes.mapTo(mutableSetOf()) { it.kind }
    fun metrics(vararg wanted: NoteKind): List<HcMetric> =
        workout.notes.filter { it.kind in wanted }.mapNotNull { it.metric }.distinct().sorted()

    val notGranted = metrics(NoteKind.METRIC_NOT_GRANTED)
    if (notGranted.isNotEmpty()) Warning(stringResource(R.string.import_note_not_granted, metricList(notGranted)))
    val unreliable = metrics(NoteKind.RECORDS_OUTSIDE_SESSION, NoteKind.OVERLAPPING_RECORDS)
    if (unreliable.isNotEmpty()) Warning(stringResource(R.string.import_note_unreliable, metricList(unreliable)))
    val conflicting = metrics(NoteKind.CONFLICTING_SAMPLES)
    if (conflicting.isNotEmpty()) Warning(stringResource(R.string.import_note_conflicting, metricList(conflicting)))

    if (NoteKind.ENERGY_INCONSISTENT in kinds) Warning(stringResource(R.string.import_note_energy))
    if (NoteKind.PAUSES_INVALID in kinds) Warning(stringResource(R.string.import_note_pauses))
    if (NoteKind.LAPS_OUTSIDE_SESSION in kinds) Warning(stringResource(R.string.import_note_laps))
    if (NoteKind.SPORT_UNMAPPED in kinds) Warning(stringResource(R.string.import_note_sport_unmapped))
    if (NoteKind.SPORT_FROM_ROUTE in kinds) Warning(stringResource(R.string.import_note_sport_from_route))
    if (hasExcludedRoute(workout)) Warning(stringResource(R.string.import_note_route_excluded))
}

@Composable
private fun metricList(metrics: List<HcMetric>): String {
    val names = metrics.map {
        stringResource(
            when (it) {
                HcMetric.DISTANCE -> R.string.import_metric_distance
                HcMetric.STEPS -> R.string.import_metric_steps
                HcMetric.ACTIVE_ENERGY -> R.string.import_metric_active_energy
                HcMetric.TOTAL_ENERGY -> R.string.import_metric_total_energy
                HcMetric.HEART_RATE -> R.string.import_metric_heart_rate
                HcMetric.SPEED -> R.string.import_metric_speed
            },
        )
    }
    return names.joinToString(", ")
}

@Composable
private fun Warning(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ImportActions(
    refused: Boolean,
    selected: Int,
    eligible: Int,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!refused) {
            Text(
                text = stringResource(R.string.import_selection_count, selected, eligible),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (busy) {
                Text(
                    text = stringResource(R.string.import_saving),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Button(
                onClick = onConfirm,
                enabled = !busy && selected > 0,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.import_confirm, selected))
            }
        }
        OutlinedButton(
            onClick = onCancel,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.import_cancel))
        }
    }
}
