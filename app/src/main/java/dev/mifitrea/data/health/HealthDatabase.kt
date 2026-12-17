package dev.mifitrea.data.health

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import dev.mifitrea.ui.health.HealthOrigin
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * Almacén propio de las series de la pulsera, separado de entrenamientos y báscula para no migrar sus bases.
 * Cada tabla incluye el origen en la clave natural: una fila DEMO nunca puede pisar ni duplicar una real.
 * Instantes como segundos + nanos UTC; días como fecha ISO local según la fuente. Las columnas anulables
 * guardan la ausencia; 0 solo se guarda si la fuente lo ha medido.
 */

/** Procedencia común a todas las filas. */
internal data class SourceColumns(
    val device: String?,
    val firmware: String?,
    @ColumnInfo(name = "received_s") val receivedSeconds: Long,
    @ColumnInfo(name = "received_nano") val receivedNanos: Int,
) {
    val receivedAt: Instant get() = Instant.ofEpochSecond(receivedSeconds, receivedNanos.toLong())

    companion object {
        fun of(p: HealthProvenance) = SourceColumns(p.device, p.firmware, p.receivedAt.epochSecond, p.receivedAt.nano)
    }
}

@Entity(tableName = "activity_day", primaryKeys = ["origin", "day"])
internal data class ActivityRow(
    val origin: HealthOrigin,
    val day: String,
    val steps: Long?,
    @ColumnInfo(name = "active_minutes") val activeMinutes: Int?,
    @ColumnInfo(name = "active_kcal") val activeKcal: Double?,
    @Embedded val source: SourceColumns,
)

@Entity(tableName = "sleep_night", primaryKeys = ["key"], indices = [Index("origin", "day")])
internal data class NightRow(
    /** origin/segundos.nanos del inicio en cama: clave natural de la noche. */
    val key: String,
    val origin: HealthOrigin,
    val day: String,
    @ColumnInfo(name = "start_s") val startSeconds: Long,
    @ColumnInfo(name = "start_nano") val startNanos: Int,
    @ColumnInfo(name = "end_s") val endSeconds: Long,
    @ColumnInfo(name = "end_nano") val endNanos: Int,
    val zone: String,
    val score: Int?,
    @ColumnInfo(name = "latency_ms") val latencyMillis: Long?,
    @Embedded val source: SourceColumns,
)

@Entity(
    tableName = "sleep_span", primaryKeys = ["night", "start_s", "start_nano"],
    foreignKeys = [ForeignKey(
        entity = NightRow::class, parentColumns = ["key"], childColumns = ["night"], onDelete = ForeignKey.CASCADE,
    )],
)
internal data class SpanRow(
    val night: String,
    val stage: String,
    @ColumnInfo(name = "start_s") val startSeconds: Long,
    @ColumnInfo(name = "start_nano") val startNanos: Int,
    @ColumnInfo(name = "end_s") val endSeconds: Long,
    @ColumnInfo(name = "end_nano") val endNanos: Int,
)

internal data class NightWithSpans(
    @Embedded val night: NightRow,
    @Relation(parentColumn = "key", entityColumn = "night") val spans: List<SpanRow>,
)

@Entity(tableName = "health_sample", primaryKeys = ["origin", "metric", "at_s", "at_nano"])
internal data class SampleRow(
    val origin: HealthOrigin,
    val metric: HealthMetric,
    @ColumnInfo(name = "at_s") val atSeconds: Long,
    @ColumnInfo(name = "at_nano") val atNanos: Int,
    val value: Double,
    @Embedded val source: SourceColumns,
)

@Entity(tableName = "vitality_day", primaryKeys = ["origin", "day"])
internal data class VitalityRow(
    val origin: HealthOrigin,
    val day: String,
    val points: Int,
    val low: Int?,
    val medium: Int?,
    val high: Int?,
    @Embedded val source: SourceColumns,
)

/** Avance por fuente. Solo se escribe en la misma transacción que el lote que lo justifica. */
@Entity(tableName = "health_cursor", primaryKeys = ["source_id"])
internal data class CursorRow(
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "until_s") val untilSeconds: Long,
    @ColumnInfo(name = "until_nano") val untilNanos: Int,
)

@Dao
internal interface HealthDao {
    @Query("SELECT * FROM activity_day WHERE origin IN (:origins) ORDER BY day, origin")
    fun activity(origins: List<String>): Flow<List<ActivityRow>>

    @Transaction
    @Query("SELECT * FROM sleep_night WHERE origin IN (:origins) ORDER BY start_s, start_nano, origin")
    fun nights(origins: List<String>): Flow<List<NightWithSpans>>

    @Query("SELECT * FROM health_sample WHERE origin IN (:origins) ORDER BY at_s, at_nano, origin")
    fun samples(origins: List<String>): Flow<List<SampleRow>>

    @Query("SELECT * FROM vitality_day WHERE origin IN (:origins) ORDER BY day, origin")
    fun vitality(origins: List<String>): Flow<List<VitalityRow>>

    @Query("SELECT * FROM activity_day WHERE origin = :origin AND day = :day")
    suspend fun findActivity(origin: HealthOrigin, day: String): ActivityRow?

    @Transaction
    @Query("SELECT * FROM sleep_night WHERE `key` = :key")
    suspend fun findNight(key: String): NightWithSpans?

    @Query("SELECT * FROM health_sample WHERE origin = :origin AND metric = :metric AND at_s = :seconds AND at_nano = :nanos")
    suspend fun findSample(origin: HealthOrigin, metric: HealthMetric, seconds: Long, nanos: Int): SampleRow?

    @Query("SELECT * FROM vitality_day WHERE origin = :origin AND day = :day")
    suspend fun findVitality(origin: HealthOrigin, day: String): VitalityRow?

    @Query("SELECT * FROM health_cursor WHERE source_id = :sourceId")
    suspend fun cursor(sourceId: String): CursorRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: ActivityRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: SampleRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: VitalityRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(row: CursorRow)
    @Insert suspend fun insert(row: NightRow)
    @Insert suspend fun insert(rows: List<SpanRow>)
    @Query("DELETE FROM sleep_night WHERE `key` = :key") suspend fun deleteNight(key: String)

    @Query("SELECT COUNT(*) FROM health_sample")
    suspend fun sampleCount(): Int
}

@Database(
    entities = [ActivityRow::class, NightRow::class, SpanRow::class, SampleRow::class, VitalityRow::class, CursorRow::class],
    version = HealthDatabase.VERSION,
    exportSchema = true,
)
internal abstract class HealthDatabase : RoomDatabase() {
    abstract fun dao(): HealthDao

    companion object {
        /** Al subirla, añadir una Migration sin destrucción y su prueba con el esquema de app/schemas. */
        const val VERSION = 1
        const val FILE = "mifitrea-health.db"

        fun build(context: Context, name: String = FILE): HealthDatabase =
            Room.databaseBuilder(context.applicationContext, HealthDatabase::class.java, name).build()
    }
}
