package dev.mifitrea.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SessionEntity::class, PauseEntity::class, LapEntity::class, SeriesEntity::class,
        SampleChunkEntity::class, RouteChunkEntity::class, PendingChunkEntity::class, SyncStateEntity::class,
        ImportProvenanceEntity::class,
    ],
    version = WorkoutDatabase.VERSION,
    exportSchema = true,
)
internal abstract class WorkoutDatabase : RoomDatabase() {
    abstract fun dao(): WorkoutDao

    companion object {
        const val VERSION = 2

        /**
         * Construye la base en el almacenamiento privado de la app ([name] relativo → getDatabasePath) o en un
         * fichero concreto ([name] absoluto, para pruebas). No se llama a fallbackToDestructiveMigration: si falta
         * una migración Room lanza una excepción en lugar de borrar el historial.
         */
        fun build(context: Context, name: String, migrations: Array<Migration> = WorkoutMigrations.ALL): WorkoutDatabase =
            Room.databaseBuilder(context.applicationContext, WorkoutDatabase::class.java, name)
                .addMigrations(*migrations)
                .build()
    }
}

/**
 * Migraciones sin destrucción. Al subir [WorkoutDatabase.VERSION] se añade aquí una Migration(n, n+1) que
 * conserve los datos, y una prueba con el esquema exportado en app/schemas/.
 *
 * Android ejecuta onUpgrade dentro de una transacción: si una migración falla, la base queda en la versión
 * anterior con sus datos (RoomMigrationTest lo comprueba).
 */
internal object WorkoutMigrations {

    /** 1 → 2: sólo añade import_provenance. No toca filas existentes; en v1 no había sesiones importadas confirmadas. */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `$T_IMPORT_PROVENANCE` (`source_id` TEXT NOT NULL, `external_id` TEXT NOT NULL, " +
                    "`origin` TEXT NOT NULL, `intermediary` TEXT NOT NULL, `version_modified_s` INTEGER NOT NULL, " +
                    "`version_modified_nano` INTEGER NOT NULL, `client_version` INTEGER NOT NULL, " +
                    "`raw_exercise_type` INTEGER NOT NULL, `notes` TEXT NOT NULL, `retained_metrics` TEXT NOT NULL, " +
                    "`confirmed_at_s` INTEGER NOT NULL, `confirmed_at_nano` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`source_id`, `external_id`), FOREIGN KEY(`source_id`, `external_id`) " +
                    "REFERENCES `$T_SESSION`(`source_id`, `external_id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)
}
