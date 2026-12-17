package dev.mifitrea.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/*
 * Esquema Room de entrenamientos (versión 2; la 1 no tenía import_provenance).
 *
 * Criterios:
 *  - Clave de sesión compuesta (source_id, external_id), igual que SessionKey.
 *  - Instantes y duraciones con precisión completa: segundos epoch UTC (INTEGER) + nanosegundos (INTEGER).
 *  - Métricas ausentes como NULL, nunca 0. Enumeraciones por nombre (estable si cambia el orden).
 *  - Series de muestras, rutas y fragmentos pendientes en trozos BLOB acotados (ver BinaryCodec), para que
 *    ninguna fila se acerque al límite de CursorWindow (2 MB) aunque la serie sea muy larga.
 *  - Las tablas hijas cuelgan de la sesión con ON DELETE CASCADE; el almacén además las borra explícitamente.
 */

internal const val T_SESSION = "workout_session"
internal const val T_PAUSE = "session_pause"
internal const val T_LAP = "session_lap"
internal const val T_SERIES = "sample_series"
internal const val T_SAMPLE_CHUNK = "sample_chunk"
internal const val T_ROUTE_CHUNK = "route_chunk"
internal const val T_PENDING_CHUNK = "pending_fragment_chunk"
internal const val T_SYNC_STATE = "sync_state"
internal const val T_IMPORT_PROVENANCE = "import_provenance"

private const val SRC = "source_id"
private const val EXT = "external_id"

@Entity(
    tableName = T_SESSION,
    primaryKeys = [SRC, EXT],
    indices = [
        Index(value = ["seq"], unique = true),
        Index(value = ["start_epoch_s"]),
        Index(value = ["dup_source_id", "dup_external_id"]),
    ],
)
internal data class SessionEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    /** Orden de primera inserción; se conserva al actualizar (mismo orden que InMemoryWorkoutStore.all()). */
    @ColumnInfo(name = "seq") val seq: Long,
    @ColumnInfo(name = "provenance") val provenance: String,
    @ColumnInfo(name = "intermediary") val intermediary: String?,
    @ColumnInfo(name = "sport") val sport: String,
    @ColumnInfo(name = "start_epoch_s") val startEpochS: Long,
    @ColumnInfo(name = "start_nano") val startNano: Int,
    @ColumnInfo(name = "end_epoch_s") val endEpochS: Long,
    @ColumnInfo(name = "end_nano") val endNano: Int,
    /** ZoneId.id: región ("Europe/Madrid") u offset ("+02:00", "Z"). */
    @ColumnInfo(name = "zone_id") val zoneId: String,
    /** false = Pauses.Unknown; true = Pauses.Documented (las filas de session_pause, posiblemente ninguna). */
    @ColumnInfo(name = "pauses_documented") val pausesDocumented: Boolean,
    @ColumnInfo(name = "distance_m") val distanceM: Double?,
    @ColumnInfo(name = "steps") val steps: Long?,
    @ColumnInfo(name = "active_kcal") val activeKcal: Double?,
    @ColumnInfo(name = "total_kcal") val totalKcal: Double?,
    @ColumnInfo(name = "avg_hr") val avgHeartRate: Int?,
    @ColumnInfo(name = "max_hr") val maxHeartRate: Int?,
    @ColumnInfo(name = "active_duration_s") val activeDurationS: Long?,
    @ColumnInfo(name = "active_duration_nano") val activeDurationNano: Int?,
    /** null = sesión sin ruta. Los puntos están en route_chunk. */
    @ColumnInfo(name = "route_origin") val routeOrigin: String?,
    /** Nombres de FragmentKind separados por comas. */
    @ColumnInfo(name = "received") val received: String,
    @ColumnInfo(name = "expected") val expected: String,
    @ColumnInfo(name = "dup_source_id") val dupSourceId: String?,
    @ColumnInfo(name = "dup_external_id") val dupExternalId: String?,
)

@Entity(
    tableName = T_PAUSE,
    primaryKeys = [SRC, EXT, "position"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = [SRC, EXT], childColumns = [SRC, EXT], onDelete = ForeignKey.CASCADE)],
)
internal data class PauseEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "start_epoch_s") val startEpochS: Long,
    @ColumnInfo(name = "start_nano") val startNano: Int,
    @ColumnInfo(name = "end_epoch_s") val endEpochS: Long,
    @ColumnInfo(name = "end_nano") val endNano: Int,
)

@Entity(
    tableName = T_LAP,
    primaryKeys = [SRC, EXT, "position"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = [SRC, EXT], childColumns = [SRC, EXT], onDelete = ForeignKey.CASCADE)],
)
internal data class LapEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    /** Posición en la lista; lap_index es el número que declara el proveedor. */
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "lap_index") val lapIndex: Int,
    @ColumnInfo(name = "start_epoch_s") val startEpochS: Long,
    @ColumnInfo(name = "start_nano") val startNano: Int,
    @ColumnInfo(name = "end_epoch_s") val endEpochS: Long,
    @ColumnInfo(name = "end_nano") val endNano: Int,
    @ColumnInfo(name = "distance_m") val distanceM: Double?,
    @ColumnInfo(name = "active_kcal") val activeKcal: Double?,
    @ColumnInfo(name = "total_kcal") val totalKcal: Double?,
    @ColumnInfo(name = "avg_hr") val avgHeartRate: Int?,
)

@Entity(
    tableName = T_SERIES,
    primaryKeys = [SRC, EXT, "type"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = [SRC, EXT], childColumns = [SRC, EXT], onDelete = ForeignKey.CASCADE)],
)
internal data class SeriesEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "nominal_period_s") val nominalPeriodS: Long?,
    @ColumnInfo(name = "nominal_period_nano") val nominalPeriodNano: Int?,
    /** Total de puntos; se contrasta al leer con la suma de los trozos. */
    @ColumnInfo(name = "point_count") val pointCount: Int,
)

@Entity(
    tableName = T_SAMPLE_CHUNK,
    primaryKeys = [SRC, EXT, "type", "chunk"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = [SRC, EXT], childColumns = [SRC, EXT], onDelete = ForeignKey.CASCADE)],
)
internal class SampleChunkEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "chunk") val chunk: Int,
    @ColumnInfo(name = "point_count") val pointCount: Int,
    @ColumnInfo(name = "data", typeAffinity = ColumnInfo.BLOB) val data: ByteArray,
)

@Entity(
    tableName = T_ROUTE_CHUNK,
    primaryKeys = [SRC, EXT, "chunk"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = [SRC, EXT], childColumns = [SRC, EXT], onDelete = ForeignKey.CASCADE)],
)
internal class RouteChunkEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    @ColumnInfo(name = "chunk") val chunk: Int,
    @ColumnInfo(name = "point_count") val pointCount: Int,
    @ColumnInfo(name = "data", typeAffinity = ColumnInfo.BLOB) val data: ByteArray,
)

/**
 * Fragmentos que esperan su resumen. Sin clave foránea: por definición su sesión aún no existe.
 * Cada fragmento se codifica entero (BinaryCodec) y se reparte en trozos ordenados por (position, chunk).
 */
@Entity(tableName = T_PENDING_CHUNK, primaryKeys = [SRC, EXT, "position", "chunk"])
internal class PendingChunkEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "chunk") val chunk: Int,
    /** Nombre de FragmentKind; informativo, el contenido manda. */
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "data", typeAffinity = ColumnInfo.BLOB) val data: ByteArray,
)

@Entity(tableName = T_SYNC_STATE, primaryKeys = [SRC])
internal data class SyncStateEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = "confirmed_cursor") val confirmedCursor: String?,
    @ColumnInfo(name = "last_completed_s") val lastCompletedS: Long?,
    @ColumnInfo(name = "last_completed_nano") val lastCompletedNano: Int?,
    @ColumnInfo(name = "last_attempt_s") val lastAttemptS: Long?,
    @ColumnInfo(name = "last_attempt_nano") val lastAttemptNano: Int?,
    /** Nombre de SyncError; nunca texto libre. */
    @ColumnInfo(name = "last_error") val lastError: String?,
    @ColumnInfo(name = "unacknowledged_cursor") val unacknowledgedCursor: String?,
)

/**
 * Versión 2. Procedencia de una sesión importada y confirmada por el usuario (una fila por clave).
 * Sólo enumerados, números y el paquete de origen: ningún texto libre, nombre de dispositivo ni coordenada.
 * Si se cambian columnas, actualizar también WorkoutMigrations.MIGRATION_1_2 (debe crear exactamente esta tabla).
 */
@Entity(
    tableName = T_IMPORT_PROVENANCE,
    primaryKeys = [SRC, EXT],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = [SRC, EXT], childColumns = [SRC, EXT], onDelete = ForeignKey.CASCADE)],
)
internal data class ImportProvenanceEntity(
    @ColumnInfo(name = SRC) val sourceId: String,
    @ColumnInfo(name = EXT) val externalId: String,
    /** Paquete de la app de origen (p. ej. Mi Fitness), tal como lo declara Health Connect. */
    @ColumnInfo(name = "origin") val origin: String,
    @ColumnInfo(name = "intermediary") val intermediary: String,
    /** SourceVersion: lastModified (segundos + nanos) y clientRecordVersion. */
    @ColumnInfo(name = "version_modified_s") val versionModifiedS: Long,
    @ColumnInfo(name = "version_modified_nano") val versionModifiedNano: Int,
    @ColumnInfo(name = "client_version") val clientVersion: Long,
    /** Código de tipo de ejercicio de plataforma sin traducir. */
    @ColumnInfo(name = "raw_exercise_type") val rawExerciseType: Int,
    /** Avisos NoteKind[:HcMetric] separados por comas, ordenados. */
    @ColumnInfo(name = "notes") val notes: String,
    /** Nombres de HcMetric conservados de una lectura anterior por falta de permiso en la última. */
    @ColumnInfo(name = "retained_metrics") val retainedMetrics: String,
    @ColumnInfo(name = "confirmed_at_s") val confirmedAtS: Long,
    @ColumnInfo(name = "confirmed_at_nano") val confirmedAtNano: Int,
)
