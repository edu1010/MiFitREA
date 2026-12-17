package dev.mifitrea.data.scale

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.withTransaction
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "weighing", primaryKeys = ["key"])
internal data class Weighing(
    val key: String, val id: String, val source: ScaleOrigin, val seconds: Long, val nanos: Int,
    val zone: String, val bodyType: String?,
)

@Entity(
    tableName = "indicator", primaryKeys = ["parent", "metric"],
    foreignKeys = [ForeignKey(
        entity = Weighing::class, parentColumns = ["key"], childColumns = ["parent"],
        onDelete = ForeignKey.CASCADE,
    )],
)
internal data class Indicator(val parent: String, val metric: ScaleMetric, val value: Double, val calculated: Boolean)

internal data class ReadingRow(
    @Embedded val header: Weighing,
    @Relation(parentColumn = "key", entityColumn = "parent") val fields: List<Indicator>,
) {
    fun reading() = ScaleReading(
        header.id, Instant.ofEpochSecond(header.seconds, header.nanos.toLong()), ZoneId.of(header.zone),
        header.source, fields.associate { it.metric to it.value }, header.bodyType,
        fields.filter { it.calculated }.mapTo(mutableSetOf()) { it.metric },
    )
}

@Dao
internal interface ScaleDao {
    @Transaction
    @Query("SELECT * FROM weighing ORDER BY seconds, nanos, `key`")
    fun history(): Flow<List<ReadingRow>>

    @Transaction
    @Query("SELECT * FROM weighing WHERE `key` = :key")
    suspend fun find(key: String): ReadingRow?

    @Insert suspend fun insert(header: Weighing)
    @Insert suspend fun insert(fields: List<Indicator>)
    @Query("DELETE FROM weighing WHERE `key` = :key") suspend fun delete(key: String)
}

@Database(entities = [Weighing::class, Indicator::class], version = 1, exportSchema = true)
internal abstract class ScaleDatabase : RoomDatabase() {
    abstract fun dao(): ScaleDao
}

internal enum class SaveReading { NEW, UNCHANGED, ENRICHED, CONFLICT }

/** Call only for final measurements assigned to the owner. Never identify a reading by weight. */
internal class ScaleStore(private val db: ScaleDatabase) {
    private val dao = db.dao()
    val readings = dao.history().map { rows -> rows.map(ReadingRow::reading) }

    suspend fun save(reading: ScaleReading): SaveReading {
        require(reading.origin != ScaleOrigin.DEMO)
        val key = "${reading.origin.name}/${reading.id}"
        return db.withTransaction {
            val old = dao.find(key)?.reading()
            val merged = if (old == null) reading else {
                if (old.at != reading.at || old.zone != reading.zone ||
                    (old.bodyType != null && reading.bodyType != null && old.bodyType != reading.bodyType) ||
                    old.values.any { (metric, value) ->
                        metric in reading.values && (reading.values[metric] != value ||
                            (metric in old.calculated) != (metric in reading.calculated))
                    }
                ) return@withTransaction SaveReading.CONFLICT
                old.copy(values = old.values + reading.values, calculated = old.calculated + reading.calculated,
                    bodyType = old.bodyType ?: reading.bodyType)
            }
            if (merged == old) return@withTransaction SaveReading.UNCHANGED
            if (old != null) dao.delete(key)
            dao.insert(Weighing(key, merged.id, merged.origin, merged.at.epochSecond, merged.at.nano,
                merged.zone.id, merged.bodyType))
            dao.insert(merged.values.map { (metric, value) -> Indicator(key, metric, value, metric in merged.calculated) })
            if (old == null) SaveReading.NEW else SaveReading.ENRICHED
        }
    }

    companion object {
        @Volatile private var instance: ScaleStore? = null
        fun open(context: Context): ScaleStore = instance ?: synchronized(this) {
            instance ?: ScaleStore(Room.databaseBuilder(
                context.applicationContext, ScaleDatabase::class.java, "mifitrea-scale.db",
            ).build()).also { instance = it }
        }
    }
}
