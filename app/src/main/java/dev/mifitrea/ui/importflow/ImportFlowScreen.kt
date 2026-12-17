package dev.mifitrea.ui.importflow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mifitrea.R
import dev.mifitrea.data.local.BatchRefusal
import dev.mifitrea.data.local.CheckpointBlocker
import dev.mifitrea.data.local.ImportCommitResult
import dev.mifitrea.data.local.ImportCommitStatus
import dev.mifitrea.data.local.KeyRefusal
import dev.mifitrea.ui.imports.ImportPreviewScreen

/**
 * Optional entry to review what Mi Fitness has shared with Health Connect. Call it inside the app theme.
 *
 * Nothing is read until the user presses the button. System Back and every cancel button go through the
 * same path: a preview or a read in progress is dropped without saving and the entry is shown again, a
 * finished or failed attempt returns to the entry, and the entry itself calls [onExit]. While a save is
 * under way Back does nothing.
 */
@Composable
fun ImportFlowScreen(
    model: ImportFlowViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    onRead: () -> Unit = { model.read() },
    onOpenMiFitness: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    bandPanel: (@Composable () -> Unit)? = null,
) {
    val state by model.state.collectAsStateWithLifecycle()

    // Reads the model, not the composed state, so a press that races a recomposition sees the save.
    val back: () -> Unit = {
        when (val now = model.state.value) {
            ImportFlowState.Idle, ImportFlowState.Unavailable -> onExit()
            ImportFlowState.Reading -> model.cancel()
            is ImportFlowState.Preview -> if (!now.saving) model.cancel()
            ImportFlowState.MissingPermission,
            ImportFlowState.Revoked,
            ImportFlowState.ReadFailed,
            ImportFlowState.SaveFailed,
            is ImportFlowState.Result,
            -> model.reset()
        }
    }
    BackHandler(onBack = back)

    /** Leaves the flow from a finished or failed attempt, so that coming back starts at the entry. */
    val exit: () -> Unit = {
        model.reset()
        onExit()
    }

    when (val current = state) {
        is ImportFlowState.Preview -> ImportPreviewScreen(
            batch = current.batch,
            onConfirm = { selected -> model.confirm(current.batch, selected) },
            onCancel = back,
            modifier = modifier,
            busy = current.saving,
        )

        ImportFlowState.Idle -> Page(current, modifier) {
            bandPanel?.invoke()
            Title(R.string.import_flow_title)
            Paragraph(R.string.import_flow_origin)
            if (onOpenMiFitness != null) {
                Paragraph(R.string.import_flow_no_bluetooth)
                SecondaryButton(R.string.sync_open_mi, onClick = onOpenMiFitness)
            }
            Paragraph(R.string.import_flow_permissions)
            Paragraph(R.string.import_flow_routes)
            Paragraph(R.string.import_flow_privacy)
            MainButton(R.string.import_flow_read, "import_read", onRead)
            if (onSettings != null) SecondaryButton(R.string.sync_access, onClick = onSettings)
            SecondaryButton(R.string.import_flow_close, onClick = back)
        }

        ImportFlowState.Reading -> Page(current, modifier) {
            Title(R.string.import_flow_reading_title)
            Paragraph(R.string.import_flow_reading)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SecondaryButton(R.string.import_flow_cancel, onClick = back)
        }

        ImportFlowState.Unavailable -> Page(current, modifier) {
            bandPanel?.invoke()
            Title(R.string.import_flow_unavailable_title)
            Paragraph(R.string.import_flow_unavailable)
            SecondaryButton(R.string.import_flow_close, "import_exit", exit)
        }

        ImportFlowState.MissingPermission ->
            Failure(current, R.string.import_flow_permission_title, R.string.import_flow_permission, back, exit, modifier)

        ImportFlowState.Revoked ->
            Failure(current, R.string.import_flow_revoked_title, R.string.import_flow_revoked, back, exit, modifier)

        ImportFlowState.ReadFailed ->
            Failure(current, R.string.import_flow_read_failed_title, R.string.import_flow_read_failed, back, exit, modifier)

        ImportFlowState.SaveFailed ->
            Failure(current, R.string.import_flow_save_failed_title, R.string.import_flow_save_failed, back, exit, modifier)

        is ImportFlowState.Result -> Page(current, modifier) {
            ResultDetails(current.result)
            MainButton(R.string.import_flow_back, onClick = back)
            SecondaryButton(R.string.import_flow_close, "import_exit", exit)
        }
    }
}

/** A scrolling page, so that large text never hides an action. Each state starts at the top. */
@Composable
private fun Page(state: ImportFlowState, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(modifier = modifier.fillMaxSize()) {
        key(state::class) {
            Column(
                modifier = Modifier
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun Failure(
    state: ImportFlowState,
    title: Int,
    body: Int,
    onBack: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier,
) {
    Page(state, modifier) {
        Title(title)
        Paragraph(body)
        MainButton(R.string.import_flow_back, onClick = onBack)
        SecondaryButton(R.string.import_flow_close, "import_exit", onExit)
    }
}

/** Counts and fixed sentences only: no keys, source names or exception text. */
@Composable
private fun ResultDetails(result: ImportCommitResult) {
    val written = result.created + result.updated
    val conflicts = result.crossSourceConflicts.size
    val (title, summary) = when (result.status) {
        ImportCommitStatus.COMPLETED -> when {
            conflicts > 0 -> R.string.import_flow_conflicts_title to R.string.import_flow_conflicts
            written == 0 -> R.string.import_flow_unchanged_title to R.string.import_flow_unchanged
            else -> R.string.import_flow_done_title to R.string.import_flow_done
        }
        ImportCommitStatus.PARTIAL -> R.string.import_flow_partial_title to
            if (written == 0) R.string.import_flow_partial_unwritten else R.string.import_flow_partial
        ImportCommitStatus.NOTHING_SELECTED -> R.string.import_flow_nothing_title to R.string.import_flow_nothing
        ImportCommitStatus.REFUSED -> R.string.import_flow_refused_title to R.string.import_flow_refused
        ImportCommitStatus.FAILED -> R.string.import_flow_save_failed_title to R.string.import_flow_save_failed
    }
    Title(title)
    Paragraph(summary)

    when (result.batchRefusal) {
        BatchRefusal.MIXED_ORIGINS -> Paragraph(R.string.import_flow_refused_mixed)
        BatchRefusal.ORIGIN_NOT_ALLOWED -> Paragraph(R.string.import_flow_refused_origin)
        null -> Unit
    }

    Count(R.string.import_flow_count_created, result.created)
    Count(R.string.import_flow_count_updated, result.updated)
    Count(R.string.import_flow_count_unchanged, result.unchanged)
    Count(R.string.import_flow_count_stale, result.stale)
    Count(R.string.import_flow_count_retained, result.retainedMetricSessions)
    Count(R.string.import_flow_count_duplicates, result.linkedAsDuplicate)
    Count(R.string.import_flow_count_conflicts, conflicts)
    Count(R.string.import_flow_count_unselected, result.unselected)
    Count(R.string.import_flow_count_rejected, result.batchRejected)
    Count(R.string.import_flow_count_skipped, result.skippedOtherOrigins)
    KeyRefusal.entries.forEach { reason ->
        Count(refusalText(reason), result.refused.values.count { it == reason })
    }

    if (CheckpointBlocker.INCOMPLETE_SESSIONS in result.blockers) Paragraph(R.string.import_flow_incomplete)
    if (CheckpointBlocker.CURSOR_UNREADABLE in result.blockers) Paragraph(R.string.import_flow_mark_unreadable)
}

private fun refusalText(reason: KeyRefusal): Int = when (reason) {
    KeyRefusal.NOT_IN_BATCH -> R.string.import_flow_key_not_in_batch
    KeyRefusal.NOT_IMPORTED -> R.string.import_flow_key_not_imported
    KeyRefusal.PRESET_DUPLICATE -> R.string.import_flow_key_duplicate
    KeyRefusal.SOURCE_INCOHERENT -> R.string.import_flow_key_source
    KeyRefusal.ROUTE_NOT_ALLOWED -> R.string.import_flow_key_route
    KeyRefusal.INVALID -> R.string.import_flow_key_invalid
}

@Composable
private fun Title(text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
    )
}

@Composable
private fun Paragraph(text: Int) {
    Text(stringResource(text))
}

/** A line of the result, shown only when there is something to count. */
@Composable
private fun Count(text: Int, count: Int) {
    if (count > 0) Text(stringResource(text, count))
}

@Composable
private fun MainButton(text: Int, tag: String? = null, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.flowButton(tag)) { Text(stringResource(text)) }
}

@Composable
private fun SecondaryButton(text: Int, tag: String? = null, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.flowButton(tag)) { Text(stringResource(text)) }
}

private fun Modifier.flowButton(tag: String?): Modifier {
    val base = fillMaxWidth().heightIn(min = 48.dp)
    return if (tag == null) base else base.testTag(tag)
}
