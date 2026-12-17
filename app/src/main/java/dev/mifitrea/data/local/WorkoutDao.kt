package dev.mifitrea.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update

@Dao
internal abstract class WorkoutDao {

    // ---------- escritura atómica ----------

    /**
     * Aplica una StoreTransaction completa en una única transacción SQLite. Cualquier excepción, incluida la de
     * [beforeState], deshace todo: sesiones, hijas, pendientes y cursor.
     */
    @Transaction
    open suspend fun write(rows: CommitRows, beforeState: (() -> Unit)?) {
        var next = maxSeq() + 1
        for (r in rows.sessions) {
            val s = r.session
            val existing = seqOf(s.sourceId, s.externalId)
            if (existing == null) {
                insertSession(s.copy(seq = next++))
            } else {
                updateSession(s.copy(seq = existing))
                deletePauses(s.sourceId, s.externalId)
                deleteLaps(s.sourceId, s.externalId)
                deleteSampleChunks(s.sourceId, s.externalId)
                deleteSeries(s.sourceId, s.externalId)
                deleteRouteChunks(s.sourceId, s.externalId)
            }
            insertPauses(r.pauses)
            insertLaps(r.laps)
            insertSeries(r.series)
            insertSampleChunks(r.sampleChunks)
            insertRouteChunks(r.routeChunks)
        }
        for ((key, chunks) in rows.pending) {
            deletePending(key.sourceId, key.externalId)
            insertPending(chunks)
        }
        beforeState?.invoke()
        rows.state?.let { putState(it) }
    }

    // ---------- lectura coherente ----------

    @Transaction
    open suspend fun loadOne(sourceId: String, externalId: String): LoadedSession? {
        val s = session(sourceId, externalId) ?: return null
        return LoadedSession(
            s,
            pauses(sourceId, externalId), laps(sourceId, externalId), series(sourceId, externalId),
            sampleChunks(sourceId, externalId), routeChunks(sourceId, externalId),
        )
    }

    @Transaction
    open suspend fun loadAll(): List<LoadedSession> {
        val sessions = allSessions()
        val pauses = allPauses().groupBy { it.sourceId to it.externalId }
        val laps = allLaps().groupBy { it.sourceId to it.externalId }
        val series = allSeries().groupBy { it.sourceId to it.externalId }
        val chunks = allSampleChunks().groupBy { it.sourceId to it.externalId }
        val route = allRouteChunks().groupBy { it.sourceId to it.externalId }
        return sessions.map { s ->
            val k = s.sourceId to s.externalId
            LoadedSession(s, pauses[k].orEmpty(), laps[k].orEmpty(), series[k].orEmpty(), chunks[k].orEmpty(), route[k].orEmpty())
        }
    }

    // ---------- sesiones ----------

    @Query("SELECT seq FROM $T_SESSION WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun seqOf(sourceId: String, externalId: String): Long?

    @Query("SELECT COALESCE(MAX(seq), 0) FROM $T_SESSION")
    abstract suspend fun maxSeq(): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertSession(e: SessionEntity)

    @Update
    abstract suspend fun updateSession(e: SessionEntity)

    @Query("SELECT * FROM $T_SESSION WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun session(sourceId: String, externalId: String): SessionEntity?

    @Query("SELECT * FROM $T_SESSION ORDER BY seq")
    abstract suspend fun allSessions(): List<SessionEntity>

    @Query("SELECT COUNT(*) FROM $T_SESSION")
    abstract suspend fun sessionCount(): Int

    // ---------- pausas ----------

    @Insert abstract suspend fun insertPauses(rows: List<PauseEntity>)

    @Query("DELETE FROM $T_PAUSE WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun deletePauses(sourceId: String, externalId: String)

    @Query("SELECT * FROM $T_PAUSE WHERE source_id = :sourceId AND external_id = :externalId ORDER BY position")
    abstract suspend fun pauses(sourceId: String, externalId: String): List<PauseEntity>

    @Query("SELECT * FROM $T_PAUSE ORDER BY source_id, external_id, position")
    abstract suspend fun allPauses(): List<PauseEntity>

    // ---------- vueltas ----------

    @Insert abstract suspend fun insertLaps(rows: List<LapEntity>)

    @Query("DELETE FROM $T_LAP WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun deleteLaps(sourceId: String, externalId: String)

    @Query("SELECT * FROM $T_LAP WHERE source_id = :sourceId AND external_id = :externalId ORDER BY position")
    abstract suspend fun laps(sourceId: String, externalId: String): List<LapEntity>

    @Query("SELECT * FROM $T_LAP ORDER BY source_id, external_id, position")
    abstract suspend fun allLaps(): List<LapEntity>

    // ---------- series y muestras ----------

    @Insert abstract suspend fun insertSeries(rows: List<SeriesEntity>)

    @Query("DELETE FROM $T_SERIES WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun deleteSeries(sourceId: String, externalId: String)

    @Query("SELECT * FROM $T_SERIES WHERE source_id = :sourceId AND external_id = :externalId ORDER BY position")
    abstract suspend fun series(sourceId: String, externalId: String): List<SeriesEntity>

    @Query("SELECT * FROM $T_SERIES ORDER BY source_id, external_id, position")
    abstract suspend fun allSeries(): List<SeriesEntity>

    @Insert abstract suspend fun insertSampleChunks(rows: List<SampleChunkEntity>)

    @Query("DELETE FROM $T_SAMPLE_CHUNK WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun deleteSampleChunks(sourceId: String, externalId: String)

    @Query("SELECT * FROM $T_SAMPLE_CHUNK WHERE source_id = :sourceId AND external_id = :externalId ORDER BY type, chunk")
    abstract suspend fun sampleChunks(sourceId: String, externalId: String): List<SampleChunkEntity>

    @Query("SELECT * FROM $T_SAMPLE_CHUNK ORDER BY source_id, external_id, type, chunk")
    abstract suspend fun allSampleChunks(): List<SampleChunkEntity>

    @Query("SELECT COUNT(*) FROM $T_SAMPLE_CHUNK")
    abstract suspend fun sampleChunkCount(): Int

    // ---------- ruta ----------

    @Insert abstract suspend fun insertRouteChunks(rows: List<RouteChunkEntity>)

    @Query("DELETE FROM $T_ROUTE_CHUNK WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun deleteRouteChunks(sourceId: String, externalId: String)

    @Query("SELECT * FROM $T_ROUTE_CHUNK WHERE source_id = :sourceId AND external_id = :externalId ORDER BY chunk")
    abstract suspend fun routeChunks(sourceId: String, externalId: String): List<RouteChunkEntity>

    @Query("SELECT * FROM $T_ROUTE_CHUNK ORDER BY source_id, external_id, chunk")
    abstract suspend fun allRouteChunks(): List<RouteChunkEntity>

    @Query("SELECT COUNT(*) FROM $T_ROUTE_CHUNK")
    abstract suspend fun routeChunkCount(): Int

    // ---------- pendientes ----------

    @Insert abstract suspend fun insertPending(rows: List<PendingChunkEntity>)

    @Query("DELETE FROM $T_PENDING_CHUNK WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun deletePending(sourceId: String, externalId: String)

    @Query("SELECT * FROM $T_PENDING_CHUNK WHERE source_id = :sourceId AND external_id = :externalId ORDER BY position, chunk")
    abstract suspend fun pending(sourceId: String, externalId: String): List<PendingChunkEntity>

    @Query("SELECT DISTINCT external_id FROM $T_PENDING_CHUNK WHERE source_id = :sourceId ORDER BY external_id")
    abstract suspend fun pendingExternalIds(sourceId: String): List<String>

    @Query("SELECT COUNT(*) FROM $T_PENDING_CHUNK")
    abstract suspend fun pendingChunkCount(): Int

    // ---------- estado de sincronización ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putState(e: SyncStateEntity)

    @Query("SELECT * FROM $T_SYNC_STATE WHERE source_id = :sourceId")
    abstract suspend fun state(sourceId: String): SyncStateEntity?

    // ---------- procedencia de importaciones (v2) ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putProvenance(rows: List<ImportProvenanceEntity>)

    @Query("SELECT * FROM $T_IMPORT_PROVENANCE WHERE source_id = :sourceId AND external_id = :externalId")
    abstract suspend fun provenance(sourceId: String, externalId: String): ImportProvenanceEntity?

    @Query("SELECT * FROM $T_IMPORT_PROVENANCE WHERE source_id = :sourceId")
    abstract suspend fun provenanceOf(sourceId: String): List<ImportProvenanceEntity>

    @Query("SELECT COUNT(*) FROM $T_IMPORT_PROVENANCE")
    abstract suspend fun provenanceCount(): Int

    /**
     * Confirmación de importación: sesiones (y las recalculadas por coincidencia entre fuentes), procedencia y
     * marca en una única transacción. [beforeState] (sólo pruebas) se invoca justo antes de la marca.
     */
    @Transaction
    open suspend fun writeImport(rows: CommitRows, provenance: List<ImportProvenanceEntity>, beforeState: (() -> Unit)?) {
        write(CommitRows(rows.sessions, rows.pending, state = null), beforeState = null)
        putProvenance(provenance)
        beforeState?.invoke()
        rows.state?.let { putState(it) }
    }
}
