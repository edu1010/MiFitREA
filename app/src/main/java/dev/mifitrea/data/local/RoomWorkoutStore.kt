package dev.mifitrea.data.local

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.room.migration.Migration
import androidx.room.withTransaction
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.MI_FITNESS_PACKAGE
import dev.mifitrea.data.healthconnect.VersionReconciler
import dev.mifitrea.data.healthconnect.WorkoutNormalizer
import dev.mifitrea.domain.CrossSourceMatcher
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.StoreTransaction
import dev.mifitrea.domain.SyncState
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.WorkoutStore
import java.io.Closeable
import java.io.File
import java.time.Clock
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException

/**
 * Implementación Room de [WorkoutStore]. Mismo comportamiento observable que InMemoryWorkoutStore:
 *  - una sesión por (sourceId, externalId); un upsert sustituye la sesión entera y conserva su posición en [all];
 *  - [commit] es todo o nada (una transacción SQLite): sesiones, pendientes y cursor;
 *  - lo leído es igual (==) a lo escrito, con instantes y dobles exactos.
 *
 * La conversión a filas (y su validación) se hace antes de abrir la transacción; un error ahí no escribe nada.
 */
class RoomWorkoutStore private constructor(private val db: WorkoutDatabase) : WorkoutStore, Closeable {

    private val dao = db.dao()

    /** Sólo pruebas: se invoca dentro de la transacción, tras escribir sesiones y pendientes y antes del cursor. */
    @VisibleForTesting
    internal var beforeStateWrite: (() -> Unit)? = null

    /** Sólo pruebas: en [confirmImport], dentro de la transacción, tras sesiones y procedencia y antes de la marca. */
    @VisibleForTesting
    internal var beforeImportStateWrite: (() -> Unit)? = null

    /** Reloj de confirmedAt y lastCompletedAt de las importaciones. */
    @VisibleForTesting
    internal var clock: Clock = Clock.systemUTC()

    @VisibleForTesting
    internal var matcher: CrossSourceMatcher = CrossSourceMatcher()

    override suspend fun get(key: SessionKey): WorkoutSession? =
        dao.loadOne(key.sourceId, key.externalId)?.let(Mapping::toDomain)

    override suspend fun all(): List<WorkoutSession> = dao.loadAll().map(Mapping::toDomain)

    override suspend fun pending(key: SessionKey): List<SessionFragment> =
        Mapping.pendingFromRows(dao.pending(key.sourceId, key.externalId))

    override suspend fun pendingKeys(sourceId: String): Set<SessionKey> =
        dao.pendingExternalIds(sourceId).mapTo(linkedSetOf()) { SessionKey(sourceId, it) }

    override suspend fun syncState(sourceId: String): SyncState? = dao.state(sourceId)?.let(Mapping::toDomain)

    override suspend fun commit(tx: StoreTransaction) {
        val rows = CommitRows(
            sessions = tx.upserts.map(Mapping::toRows),
            pending = tx.pending.map { (k, v) -> k to Mapping.pendingRows(k, v) },
            state = tx.syncState?.let(Mapping::toEntity),
        )
        dao.write(rows, beforeStateWrite)
    }

    /**
     * Guarda las sesiones de [batch] que el usuario ha elegido en la vista previa. Ver el contrato y los límites
     * en ImportCommit.kt. Lectura, decisión y escritura (sesiones, procedencia y marca) ocurren en una sola
     * transacción: un fallo no deja nada a medias y devuelve FAILED. CancellationException se propaga.
     */
    suspend fun confirmImport(batch: ImportResult.Completed, selected: Set<SessionKey>): ImportCommitResult {
        val base = ImportCommitResult(
            status = ImportCommitStatus.NOTHING_SELECTED,
            batchRejected = batch.rejected.size,
            skippedOtherOrigins = batch.skippedOtherOrigins,
        )
        val sourceId = WorkoutNormalizer.sourceFor(MI_FITNESS_PACKAGE).id
        return try {
            db.withTransaction { confirmInTransaction(batch, selected, base, sourceId) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            val cp = runCatching { ImportCommitPlanner.cursorInstant(syncState(sourceId)).getOrNull() }.getOrNull()
            base.copy(status = ImportCommitStatus.FAILED, checkpoint = cp, blockers = setOf(CheckpointBlocker.STORE_FAILED))
        }
    }

    private suspend fun confirmInTransaction(
        batch: ImportResult.Completed,
        selected: Set<SessionKey>,
        base: ImportCommitResult,
        sourceId: String,
    ): ImportCommitResult {
        val state = dao.state(sourceId)?.let(Mapping::toDomain)
        val cursor = ImportCommitPlanner.cursorInstant(state)
        val stored = cursor.getOrNull()

        if (selected.isEmpty()) return nothingSelected(batch, base, stored)

        val before = dao.loadAll().map(Mapping::toDomain).associateBy { it.key }
        val v = ImportCommitPlanner.validate(batch, selected) { before[it]?.source }

        if (v.batchRefusal != null || v.accepted.isEmpty()) return refusedResult(batch, selected, v, base, stored)

        val now = clock.instant()
        val touched = linkedMapOf<SessionKey, WorkoutSession>()
        val provenance = mutableListOf<ImportProvenanceEntity>()
        var created = 0; var updated = 0; var unchanged = 0; var stale = 0; var retainedSessions = 0
        for (w in v.accepted) {
            val old = before[w.key]
            val oldProv = dao.provenance(w.key.sourceId, w.key.externalId)
            val oldVersion = oldProv?.let(ImportCommitPlanner::version)
            if (old != null && oldVersion != null && w.version < oldVersion) { stale++; continue }
            val (candidate, retained) = ImportCommitPlanner.withRetained(w, old, sameVersion = oldVersion != null && w.version == oldVersion)
            val sameContent = old != null && candidate == old.copy(duplicateOf = null)
            when {
                old == null -> created++
                sameContent && oldVersion != null && w.version == oldVersion -> {
                    unchanged++
                    continue
                }
                else -> updated++
            }
            if (retained.isNotEmpty()) retainedSessions++
            touched[w.key] = candidate
            provenance += ImportCommitPlanner.provenanceRow(w, retained, now)
        }

        val resolution = matcher.resolve((before + touched).values.toList())
        val upserts = resolution.sessions.filter { before[it.key] != it }
        val batchKeys = v.accepted.map { it.key }.toSet()
        val persistedBatch = resolution.sessions.filter { it.key in batchKeys }
        val conflicts = resolution.conflicts.filter { it.a in batchKeys || it.b in batchKeys }

        val blockers = ImportCommitPlanner.blockersFor(batch, v, selected, persistedBatch).toMutableSet()
        if (cursor.isFailure) blockers += CheckpointBlocker.CURSOR_UNREADABLE
        val advance = blockers.isEmpty() && (stored == null || batch.checkpoint.isAfter(stored))
        if (blockers.isEmpty() && !advance) blockers += CheckpointBlocker.CHECKPOINT_NOT_NEWER
        val newState = if (advance) {
            (state ?: SyncState(sourceId)).copy(
                confirmedCursor = batch.checkpoint.toString(), lastCompletedAt = now, lastAttemptAt = now, lastError = null,
            )
        } else null

        val rows = CommitRows(sessions = upserts.map(Mapping::toRows), pending = emptyList(), state = newState?.let(Mapping::toEntity))
        dao.writeImport(rows, provenance, beforeImportStateWrite)

        val complete = blockers.isEmpty() || blockers == setOf(CheckpointBlocker.CHECKPOINT_NOT_NEWER)
        return base.copy(
            status = if (complete) ImportCommitStatus.COMPLETED else ImportCommitStatus.PARTIAL,
            created = created, updated = updated, unchanged = unchanged, stale = stale,
            retainedMetricSessions = retainedSessions,
            linkedAsDuplicate = persistedBatch.count { it.duplicateOf != null && it.key in touched },
            crossSourceConflicts = conflicts,
            unselected = v.unselected,
            refused = v.refused,
            checkpointAdvanced = advance,
            checkpoint = if (advance) batch.checkpoint else stored,
            blockers = blockers,
        )
    }

    private fun nothingSelected(batch: ImportResult.Completed, base: ImportCommitResult, stored: Instant?) =
        base.copy(
            unselected = VersionReconciler.collapse(batch.workouts).size,
            checkpoint = stored,
            blockers = setOf(CheckpointBlocker.NOTHING_SELECTED),
        )

    /** Lote rechazado entero o ninguna clave válida: no se escribe nada. */
    private fun refusedResult(
        batch: ImportResult.Completed,
        selected: Set<SessionKey>,
        v: ImportCommitPlanner.Validation,
        base: ImportCommitResult,
        stored: Instant?,
    ): ImportCommitResult {
        val blockers = if (v.batchRefusal != null) setOf(CheckpointBlocker.BATCH_REFUSED)
        else ImportCommitPlanner.blockersFor(batch, v, selected, emptyList())
        return base.copy(
            status = ImportCommitStatus.REFUSED,
            batchRefusal = v.batchRefusal,
            refused = v.refused,
            unselected = v.unselected,
            checkpoint = stored,
            blockers = blockers,
        )
    }

    /** Procedencia de una sesión importada y confirmada; null si no lo es. */
    suspend fun importProvenance(key: SessionKey): ImportProvenance? =
        dao.provenance(key.sourceId, key.externalId)?.let(ImportCommitPlanner::toDomain)

    /** Recuentos de filas para diagnóstico y pruebas; no expone contenido. */
    @VisibleForTesting
    internal suspend fun rowCounts(): Map<String, Int> = mapOf(
        T_SESSION to dao.sessionCount(),
        T_SAMPLE_CHUNK to dao.sampleChunkCount(),
        T_ROUTE_CHUNK to dao.routeChunkCount(),
        T_PENDING_CHUNK to dao.pendingChunkCount(),
        T_IMPORT_PROVENANCE to dao.provenanceCount(),
    )

    /** Cierra la base. Si es la instancia de aplicación, la siguiente llamada a [open] abre otra. */
    override fun close() {
        synchronized(Companion) { if (shared === this) shared = null }
        db.close()
    }

    companion object {
        /** Nombre del fichero en el directorio privado de bases de datos de la app (excluido de copias). */
        const val DATABASE_NAME = "mifitrea-workouts.db"

        @Volatile private var shared: RoomWorkoutStore? = null

        /** Instancia única de aplicación sobre la base privada. Seguro entre hilos. */
        @JvmStatic
        fun open(context: Context): RoomWorkoutStore =
            shared ?: synchronized(this) {
                shared ?: RoomWorkoutStore(WorkoutDatabase.build(context, DATABASE_NAME)).also { shared = it }
            }

        /**
         * Instancia independiente sobre [file] (ruta absoluta), para pruebas de reapertura. No toca la instancia de
         * aplicación. El llamante la cierra con [close]; no abrir dos instancias a la vez sobre el mismo fichero.
         */
        @JvmStatic
        fun openFile(context: Context, file: File): RoomWorkoutStore =
            RoomWorkoutStore(WorkoutDatabase.build(context, file.absolutePath))

        /** Sólo pruebas de migración: abre [file] con un conjunto de migraciones distinto. */
        @VisibleForTesting
        internal fun openFile(context: Context, file: File, migrations: Array<Migration>): RoomWorkoutStore =
            RoomWorkoutStore(WorkoutDatabase.build(context, file.absolutePath, migrations))
    }
}
