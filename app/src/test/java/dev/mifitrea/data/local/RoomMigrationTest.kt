package dev.mifitrea.data.local

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncState
import dev.mifitrea.domain.WorkoutSession
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.Instant

/**
 * Migración 1 → 2 sobre una base v1 construida con las sentencias del esquema exportado
 * (app/schemas/dev.mifitrea.data.local.WorkoutDatabase/1.json), no con las entidades actuales.
 * Datos inventados.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMigrationTest {

    private val files = mutableListOf<File>()
    private val open = mutableListOf<RoomWorkoutStore>()

    private fun newFile() = newDbFile().also { files += it }
    private fun RoomWorkoutStore.closeNow() { close(); open -= this }

    @After fun cleanUp() {
        open.forEach { runCatching { it.close() } }
        files.forEach { it.deleteDb() }
    }

    // ---------- datos v1 ----------

    private val sessions: List<WorkoutSession> = listOf(
        richSession(hrPoints = 9_000, routePoints = 3_000),
        sparseSession(),
        DemoSessions.t01,
        DemoSessions.t02,
        DemoSessions.t02.asSource(IMPORT, "f-1").copy(duplicateOf = DemoSessions.t02.key),
    )
    private val pendingKey = SessionKey(BAND.id, "orphan-1")
    private val pending: List<SessionFragment> = run {
        val t0 = Instant.parse("2026-11-20T07:00:00.000000001Z")
        listOf(
            SessionFragment.Samples(
                pendingKey,
                SampleSeries(SampleType.HEART_RATE, Duration.ofSeconds(1), List(3_000) { Sample(t0.plusSeconds(it.toLong()), 70.0 + it % 9) }),
            ),
        )
    }
    private val state = SyncState(
        sourceId = BAND.id, confirmedCursor = "c-9",
        lastCompletedAt = Instant.parse("2026-12-01T08:00:00.5Z"),
        lastAttemptAt = Instant.parse("2026-12-01T09:00:00.987654321Z"),
        lastError = SyncError.INCOMPLETE_SESSIONS, unacknowledgedCursor = "c-10",
    )

    // ---------- pruebas ----------

    @Test fun v1_con_datos_migra_a_v2_sin_perdidas() = runBlocking<Unit> {
        val file = newFile()
        createV1(file)
        assertEquals(1, userVersion(file))

        val store = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
        assertEquals(sessions, store.all())
        sessions.forEach { assertEquals(it, store.get(it.key)) }
        assertEquals(pending, store.pending(pendingKey))
        assertEquals(state, store.syncState(BAND.id))
        assertEquals(0, store.rowCounts()[T_IMPORT_PROVENANCE])
        assertNull(store.importProvenance(sessions.first().key))
        store.closeNow()

        assertEquals(WorkoutDatabase.VERSION, userVersion(file))
        assertTrue(tableExists(file, T_IMPORT_PROVENANCE))
        // Reabrir la base ya migrada no repite la migración ni cambia nada.
        val again = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
        assertEquals(sessions, again.all())
    }

    @Test fun v1_vacia_migra_a_v2() = runBlocking<Unit> {
        val file = newFile()
        createV1(file, withData = false)
        val store = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
        assertTrue(store.all().isEmpty())
        assertEquals(0, store.rowCounts()[T_IMPORT_PROVENANCE])
        store.closeNow()
        assertEquals(2, userVersion(file))
    }

    @Test fun migracion_fallida_deshace_y_conserva_la_base_v1() = runBlocking<Unit> {
        val file = newFile()
        createV1(file)
        val failing = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                WorkoutMigrations.MIGRATION_1_2.migrate(db)
                db.execSQL("DELETE FROM $T_SESSION") // daño que debe deshacerse
                throw IllegalStateException("fallo simulado de migración")
            }
        }
        val broken = RoomWorkoutStore.openFile(appContext(), file, arrayOf(failing)).also { open += it }
        try {
            broken.all()
            fail("la migración fallida debía impedir abrir la base")
        } catch (e: Exception) {
            // Room propaga el fallo de la migración (posiblemente envuelto).
        }
        broken.closeNow()

        assertEquals(1, userVersion(file))
        assertFalse(tableExists(file, T_IMPORT_PROVENANCE))
        assertEquals(sessions.size, count(file, T_SESSION))

        // Con la migración correcta, la misma base se abre después con todo su contenido.
        val store = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
        assertEquals(sessions, store.all())
        assertEquals(state, store.syncState(BAND.id))
        assertEquals(pending, store.pending(pendingKey))
    }

    @Test fun sql_de_la_migracion_coincide_con_la_entidad() = runBlocking<Unit> {
        // Room valida la tabla creada por la migración contra ImportProvenanceEntity al abrir; si difiere lanza.
        val file = newFile()
        createV1(file, withData = false)
        val store = RoomWorkoutStore.openFile(appContext(), file).also { open += it }
        store.all()
        val fresh = RoomWorkoutStore.openFile(appContext(), newFile()).also { open += it }
        fresh.all()
        store.closeNow(); fresh.closeNow()
        assertEquals(columns(files[0], T_IMPORT_PROVENANCE), columns(files[1], T_IMPORT_PROVENANCE))
    }

    // ---------- construcción de la base v1 desde su esquema ----------

    private fun schemaV1(): JSONObject {
        val rel = "schemas/dev.mifitrea.data.local.WorkoutDatabase/1.json"
        val file = listOf(File(rel), File("app/$rel")).firstOrNull { it.isFile }
            ?: error("no se encuentra el esquema v1 ($rel) desde ${File(".").absolutePath}")
        return JSONObject(file.readText()).getJSONObject("database")
    }

    private fun createV1(file: File, withData: Boolean = true) {
        val schema = schemaV1()
        assertEquals(1, schema.getInt("version"))
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.beginTransaction()
            try {
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val e = entities.getJSONObject(i)
                    val table = e.getString("tableName")
                    db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                    val indices = e.optJSONArray("indices")
                    if (indices != null) for (j in 0 until indices.length()) {
                        db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
                if (withData) insertV1Data(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.version = 1
        }
    }

    /** Filas con los nombres de columna de v1. Si una columna no existiera en el esquema v1, insert fallaría. */
    private fun insertV1Data(db: SQLiteDatabase) {
        sessions.forEachIndexed { i, s ->
            val r = Mapping.toRows(s)
            val e = r.session
            insert(db, T_SESSION, ContentValues().apply {
                put("source_id", e.sourceId); put("external_id", e.externalId); put("seq", i + 1L)
                put("provenance", e.provenance); put("intermediary", e.intermediary); put("sport", e.sport)
                put("start_epoch_s", e.startEpochS); put("start_nano", e.startNano)
                put("end_epoch_s", e.endEpochS); put("end_nano", e.endNano); put("zone_id", e.zoneId)
                put("pauses_documented", if (e.pausesDocumented) 1 else 0)
                put("distance_m", e.distanceM); put("steps", e.steps)
                put("active_kcal", e.activeKcal); put("total_kcal", e.totalKcal)
                put("avg_hr", e.avgHeartRate); put("max_hr", e.maxHeartRate)
                put("active_duration_s", e.activeDurationS); put("active_duration_nano", e.activeDurationNano)
                put("route_origin", e.routeOrigin); put("received", e.received); put("expected", e.expected)
                put("dup_source_id", e.dupSourceId); put("dup_external_id", e.dupExternalId)
            })
            r.pauses.forEach { p ->
                insert(db, T_PAUSE, ContentValues().apply {
                    key(p.sourceId, p.externalId); put("position", p.position)
                    put("start_epoch_s", p.startEpochS); put("start_nano", p.startNano)
                    put("end_epoch_s", p.endEpochS); put("end_nano", p.endNano)
                })
            }
            r.laps.forEach { l ->
                insert(db, T_LAP, ContentValues().apply {
                    key(l.sourceId, l.externalId); put("position", l.position); put("lap_index", l.lapIndex)
                    put("start_epoch_s", l.startEpochS); put("start_nano", l.startNano)
                    put("end_epoch_s", l.endEpochS); put("end_nano", l.endNano)
                    put("distance_m", l.distanceM); put("active_kcal", l.activeKcal); put("total_kcal", l.totalKcal)
                    put("avg_hr", l.avgHeartRate)
                })
            }
            r.series.forEach { x ->
                insert(db, T_SERIES, ContentValues().apply {
                    key(x.sourceId, x.externalId); put("type", x.type); put("position", x.position)
                    put("nominal_period_s", x.nominalPeriodS); put("nominal_period_nano", x.nominalPeriodNano)
                    put("point_count", x.pointCount)
                })
            }
            r.sampleChunks.forEach { c ->
                insert(db, T_SAMPLE_CHUNK, ContentValues().apply {
                    key(c.sourceId, c.externalId); put("type", c.type); put("chunk", c.chunk)
                    put("point_count", c.pointCount); put("data", c.data)
                })
            }
            r.routeChunks.forEach { c ->
                insert(db, T_ROUTE_CHUNK, ContentValues().apply {
                    key(c.sourceId, c.externalId); put("chunk", c.chunk); put("point_count", c.pointCount); put("data", c.data)
                })
            }
        }
        Mapping.pendingRows(pendingKey, pending).forEach { c ->
            insert(db, T_PENDING_CHUNK, ContentValues().apply {
                key(c.sourceId, c.externalId); put("position", c.position); put("chunk", c.chunk)
                put("kind", c.kind); put("data", c.data)
            })
        }
        val st = Mapping.toEntity(state)
        insert(db, T_SYNC_STATE, ContentValues().apply {
            put("source_id", st.sourceId); put("confirmed_cursor", st.confirmedCursor)
            put("last_completed_s", st.lastCompletedS); put("last_completed_nano", st.lastCompletedNano)
            put("last_attempt_s", st.lastAttemptS); put("last_attempt_nano", st.lastAttemptNano)
            put("last_error", st.lastError); put("unacknowledged_cursor", st.unacknowledgedCursor)
        })
    }

    private fun ContentValues.key(src: String, ext: String) { put("source_id", src); put("external_id", ext) }

    private fun insert(db: SQLiteDatabase, table: String, v: ContentValues) {
        db.insertOrThrow(table, null, v)
    }

    // ---------- inspección directa del fichero ----------

    private fun <T> readOnly(file: File, block: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use(block)

    private fun userVersion(file: File) = readOnly(file) { it.version }

    private fun tableExists(file: File, table: String) = readOnly(file) { db ->
        db.rawQuery("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { c ->
            c.moveToFirst(); c.getInt(0) == 1
        }
    }

    private fun count(file: File, table: String) = readOnly(file) { db ->
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> c.moveToFirst(); c.getInt(0) }
    }

    /** (nombre, tipo, notnull, pk) de cada columna. */
    private fun columns(file: File, table: String) = readOnly(file) { db ->
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildList { while (c.moveToNext()) add(listOf(c.getString(1), c.getString(2), c.getInt(3), c.getInt(5))) }
        }
    }
}
