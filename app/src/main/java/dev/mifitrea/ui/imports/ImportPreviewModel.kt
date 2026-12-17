package dev.mifitrea.ui.imports

import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.ImportedWorkout
import dev.mifitrea.data.healthconnect.NoteKind
import dev.mifitrea.data.healthconnect.VersionReconciler
import dev.mifitrea.data.local.BatchRefusal
import dev.mifitrea.data.local.ImportCommitPlanner
import dev.mifitrea.data.local.KeyRefusal
import dev.mifitrea.domain.SessionKey
import java.time.ZoneId
import java.time.ZoneOffset

/** Why a workout cannot be chosen. */
internal enum class ImportBlock { UNVALIDATED_ORIGIN, HAS_ROUTE, INVALID }

/**
 * What may be shown and chosen, decided by the same [ImportCommitPlanner] that validates the save.
 * A refused batch exposes no workouts at all. Clashes with already stored sources can only be
 * detected when saving, since the screen has no access to storage.
 */
internal class ImportPreview(
    val refusal: BatchRefusal?,
    val entries: List<ImportedWorkout>,
    val blocks: Map<SessionKey, ImportBlock>,
) {
    val eligible: Set<SessionKey> = entries.map { it.key }.filterTo(mutableSetOf()) { it !in blocks }
}

internal fun previewOf(batch: ImportResult.Completed): ImportPreview {
    val entries = previewItems(batch.workouts)
    val keys = entries.mapTo(mutableSetOf()) { it.key }
    val validation = ImportCommitPlanner.validate(batch, keys) { null }
    validation.batchRefusal?.let { return ImportPreview(it, emptyList(), emptyMap()) }
    val blocks = validation.refused.mapValues { (_, reason) ->
        when (reason) {
            KeyRefusal.NOT_IMPORTED, KeyRefusal.SOURCE_INCOHERENT -> ImportBlock.UNVALIDATED_ORIGIN
            KeyRefusal.ROUTE_NOT_ALLOWED -> ImportBlock.HAS_ROUTE
            KeyRefusal.PRESET_DUPLICATE, KeyRefusal.NOT_IN_BATCH, KeyRefusal.INVALID -> ImportBlock.INVALID
        }
    }
    return ImportPreview(null, entries, blocks)
}

/** One entry per key, newest first. */
internal fun previewItems(workouts: List<ImportedWorkout>): List<ImportedWorkout> =
    VersionReconciler.collapse(workouts).sortedByDescending { it.session.interval.start }

private val routeNotes = setOf(
    NoteKind.ROUTE_OMITTED,
    NoteKind.ROUTE_NOT_GRANTED,
    NoteKind.ROUTE_CONSENT_DENIED,
    NoteKind.ROUTE_POINTS_DISCARDED,
)

internal fun hasExcludedRoute(workout: ImportedWorkout): Boolean = workout.notes.any { it.kind in routeNotes }

/** "UTC", "UTC+01:00" or a region name such as "Europe/Madrid". */
internal fun zoneLabel(zone: ZoneId): String = when {
    zone !is ZoneOffset -> zone.id
    zone == ZoneOffset.UTC -> "UTC"
    else -> "UTC${zone.id}"
}
