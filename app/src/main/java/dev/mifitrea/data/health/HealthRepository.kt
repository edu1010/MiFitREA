package dev.mifitrea.data.health

import android.content.Context
import androidx.room.withTransaction
import dev.mifitrea.ui.health.DayActivity
import dev.mifitrea.ui.health.EffortLevel
import dev.mifitrea.ui.health.HealthData
import dev.mifitrea.ui.health.HealthOrigin
import dev.mifitrea.ui.health.SleepNight
import dev.mifitrea.ui.health.SleepSpan
import dev.mifitrea.ui.health.SleepStage
import dev.mifitrea.ui.health.TimedValue
import dev.mifitrea.ui.health.VitalityDay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Recuento de una importación. Repetir el mismo lote da todo en [unchanged]. */
data class HealthImportCounts(val added: Int = 0, val updated: Int = 0, val unchanged: Int = 0) {
    operator fun plus(o: HealthImportCounts) = HealthImportCounts(added + o.added, updated + o.updated, unchanged + o.unchanged)
}

sealed interface HealthSyncResult {
    data class Imported(val counts: HealthImportCounts) : HealthSyncResult
    /** La fuente no entregó nada. No se escribe ni avanza el cursor. */
    data class Pending(val reason: BandHealthPending) : HealthSyncResult
}

/**
 * Guarda lotes de [BandHealthSource] y publica [HealthData] para la pestaña Salud.
 *
 * Deduplicación por clave natural y origen: día (actividad, vitalidad), inicio en cama (sueño) e instante por
 * métrica (muestras). Reglas al repetir una clave:
 * - Actividad y vitalidad son acumulados del día: se conserva el mayor de cada campo y un null no borra un
 *   valor previo (2 000 → 3 200 pasos muestra 3 200; nunca se suman).
 * - Noche: si cambia el contenido se sustituye entera; puntuación y latencia previas se conservan si el
 *   nuevo lote no las trae.
 * - Muestra: el último valor recibido sustituye al anterior.
 * La procedencia solo se actualiza cuando cambia el contenido.
 *
 * Mezcla: [observeReal] usa DEVICE e IMPORTED y, por día y serie, prefiere DEVICE sin sumar ambas.
 * [observe] sigue el criterio del historial de entrenamientos: los datos reales ocultan la demo y la demo
 * solo aparece si no hay ningún dato real. Nunca se combinan demo y reales en un mismo [HealthData].
 */
internal class HealthRepository(private val db: HealthDatabase) {
    private val dao = db.dao()

    /** Solo datos reales; null si no hay ninguno. */
    fun observeReal(zone: ZoneId): Flow<HealthData?> = observeOrigins(REAL, zone)

    /** Reales si existen; si no, demo guardada; si no, null. */
    fun observe(zone: ZoneId): Flow<HealthData?> =
        combine(observeOrigins(REAL, zone), observeOrigins(listOf(HealthOrigin.DEMO), zone)) { real, demo -> real ?: demo }

    /** Pide a [source] lo nuevo desde su último avance y lo guarda. El avance solo se mueve si se guarda el lote. */
    suspend fun sync(source: BandHealthSource): HealthSyncResult {
        val since = dao.cursor(source.id)?.let { Instant.ofEpochSecond(it.untilSeconds, it.untilNanos.toLong()) }
        return when (val fetched = source.fetch(since)) {
            is BandHealthFetch.Pending -> HealthSyncResult.Pending(fetched.reason)
            is BandHealthFetch.Received -> HealthSyncResult.Imported(import(fetched.batch, source.id))
        }
    }

    /** Guarda [batch] en una transacción. Con [sourceId] también registra su avance. */
    suspend fun import(batch: BandHealthBatch, sourceId: String? = null): HealthImportCounts = db.withTransaction {
        val origin = batch.origin
        val src = SourceColumns.of(batch.provenance)
        var counts = HealthImportCounts()
        batch.activity.forEach { counts += saveActivity(origin, it, src) }
        batch.sleep.forEach { counts += saveNight(origin, it, src) }
        HealthMetric.entries.forEach { m -> batch.samples(m).forEach { counts += saveSample(origin, m, it, src) } }
        batch.vitality.forEach { counts += saveVitality(origin, it, src) }
        if (sourceId != null) {
            val previous = dao.cursor(sourceId)
            val prevUntil = previous?.let { Instant.ofEpochSecond(it.untilSeconds, it.untilNanos.toLong()) }
            if (prevUntil == null || batch.until.isAfter(prevUntil)) {
                dao.put(CursorRow(sourceId, batch.until.epochSecond, batch.until.nano))
            }
        }
        counts
    }

    suspend fun cursor(sourceId: String): Instant? =
        dao.cursor(sourceId)?.let { Instant.ofEpochSecond(it.untilSeconds, it.untilNanos.toLong()) }

    private suspend fun saveActivity(origin: HealthOrigin, a: DayActivity, src: SourceColumns): HealthImportCounts {
        if (a.steps == null && a.activeMinutes == null && a.activeKcal == null) return NONE
        val day = a.day.toString()
        val old = dao.findActivity(origin, day)
        val merged = ActivityRow(
            origin, day,
            larger(old?.steps, a.steps), larger(old?.activeMinutes, a.activeMinutes), larger(old?.activeKcal, a.activeKcal),
            src,
        )
        if (old != null && old.copy(source = src) == merged) return UNCHANGED
        dao.put(merged)
        return if (old == null) ADDED else UPDATED
    }

    private suspend fun saveNight(origin: HealthOrigin, n: SleepNight, src: SourceColumns): HealthImportCounts {
        val key = "${origin.name}/${n.inBedStart.epochSecond}.${n.inBedStart.nano}"
        val old = dao.findNight(key)
        val oldNight = old?.toNight()
        val merged = n.copy(score = n.score ?: oldNight?.score, latency = n.latency ?: oldNight?.latency)
        if (oldNight != null && oldNight == normalized(merged)) return UNCHANGED
        if (old != null) dao.deleteNight(key)
        dao.insert(
            NightRow(
                key, origin, merged.day.toString(), merged.inBedStart.epochSecond, merged.inBedStart.nano,
                merged.inBedEnd.epochSecond, merged.inBedEnd.nano, merged.zone.id, merged.score,
                merged.latency?.toMillis(), src,
            ),
        )
        dao.insert(merged.spans.distinctBy { it.start }.map {
            SpanRow(key, it.stage.name, it.start.epochSecond, it.start.nano, it.end.epochSecond, it.end.nano)
        })
        return if (old == null) ADDED else UPDATED
    }

    private suspend fun saveSample(origin: HealthOrigin, m: HealthMetric, v: TimedValue, src: SourceColumns): HealthImportCounts {
        val old = dao.findSample(origin, m, v.time.epochSecond, v.time.nano)
        if (old != null && old.value == v.value) return UNCHANGED
        dao.put(SampleRow(origin, m, v.time.epochSecond, v.time.nano, v.value, src))
        return if (old == null) ADDED else UPDATED
    }

    private suspend fun saveVitality(origin: HealthOrigin, v: VitalityDay, src: SourceColumns): HealthImportCounts {
        val day = v.day.toString()
        val old = dao.findVitality(origin, day)
        val merged = VitalityRow(
            origin, day, larger(old?.points, v.points)!!,
            larger(old?.low, v.byLevel[EffortLevel.LOW]),
            larger(old?.medium, v.byLevel[EffortLevel.MEDIUM]),
            larger(old?.high, v.byLevel[EffortLevel.HIGH]),
            src,
        )
        if (old != null && old.copy(source = src) == merged) return UNCHANGED
        dao.put(merged)
        return if (old == null) ADDED else UPDATED
    }

    private fun observeOrigins(origins: List<HealthOrigin>, zone: ZoneId): Flow<HealthData?> {
        val names = origins.map { it.name }
        return combine(dao.activity(names), dao.nights(names), dao.samples(names), dao.vitality(names)) { a, n, s, v ->
            assemble(zone, a, n, s, v)
        }.distinctUntilChanged()
    }

    companion object {
        private val REAL = listOf(HealthOrigin.DEVICE, HealthOrigin.IMPORTED)
        private val NONE = HealthImportCounts()
        private val ADDED = HealthImportCounts(added = 1)
        private val UPDATED = HealthImportCounts(updated = 1)
        private val UNCHANGED = HealthImportCounts(unchanged = 1)

        @Volatile private var instance: HealthRepository? = null
        fun open(context: Context): HealthRepository = instance ?: synchronized(this) {
            instance ?: HealthRepository(HealthDatabase.build(context)).also { instance = it }
        }

        /** Mayor de dos valores; null solo si faltan ambos. */
        private fun <T : Comparable<T>> larger(a: T?, b: T?): T? = when {
            a == null -> b
            b == null -> a
            else -> if (a >= b) a else b
        }

        /** Lo que se recupera de la base al guardar [n]: latencia en ms y fases sin repetir inicio. */
        private fun normalized(n: SleepNight) = n.copy(
            latency = n.latency?.let { Duration.ofMillis(it.toMillis()) },
            spans = n.spans.distinctBy { it.start }.sortedBy { it.start },
        )

        private fun NightWithSpans.toNight() = SleepNight(
            LocalDate.parse(night.day),
            Instant.ofEpochSecond(night.startSeconds, night.startNanos.toLong()),
            Instant.ofEpochSecond(night.endSeconds, night.endNanos.toLong()),
            ZoneId.of(night.zone),
            spans.sortedWith(compareBy({ it.startSeconds }, { it.startNanos })).map {
                SleepSpan(
                    SleepStage.valueOf(it.stage),
                    Instant.ofEpochSecond(it.startSeconds, it.startNanos.toLong()),
                    Instant.ofEpochSecond(it.endSeconds, it.endNanos.toLong()),
                )
            },
            night.score,
            night.latencyMillis?.let(Duration::ofMillis),
        )

        /**
         * Construye [HealthData] eligiendo, por día y serie, el origen preferido (DEVICE antes que IMPORTED,
         * por orden del enum). Así dos fuentes solapadas no se suman.
         */
        internal fun assemble(
            zone: ZoneId,
            activity: List<ActivityRow>,
            nights: List<NightWithSpans>,
            samples: List<SampleRow>,
            vitality: List<VitalityRow>,
        ): HealthData? {
            if (activity.isEmpty() && nights.isEmpty() && samples.isEmpty() && vitality.isEmpty()) return null
            val used = mutableListOf<Pair<HealthOrigin, Instant>>()

            fun <T> preferred(rows: List<T>, origin: (T) -> HealthOrigin, group: (T) -> Any, received: (T) -> Instant): List<T> =
                rows.groupBy(group).values.flatMap { same ->
                    val best = same.minOf { origin(it).ordinal }
                    same.filter { origin(it).ordinal == best }
                }.onEach { used += origin(it) to received(it) }

            val days = preferred(activity, { it.origin }, { it.day }, { it.source.receivedAt })
                .sortedBy { it.day }
                .map { DayActivity(LocalDate.parse(it.day), it.steps, it.activeMinutes, it.activeKcal) }
            val sleep = preferred(nights, { it.night.origin }, { it.night.day }, { it.night.source.receivedAt })
                .map { it.toNight() }.sortedBy { it.inBedStart }
            val chosenSamples = preferred(
                samples, { it.origin },
                { it.metric to Instant.ofEpochSecond(it.atSeconds).atZone(zone).toLocalDate() },
                { it.source.receivedAt },
            )
            fun series(m: HealthMetric) = chosenSamples.filter { it.metric == m }
                .map { TimedValue(Instant.ofEpochSecond(it.atSeconds, it.atNanos.toLong()), it.value) }
                .sortedBy { it.time }
            val vit = preferred(vitality, { it.origin }, { it.day }, { it.source.receivedAt })
                .sortedBy { it.day }
                .map { row ->
                    val levels = listOfNotNull(
                        row.low?.let { EffortLevel.LOW to it },
                        row.medium?.let { EffortLevel.MEDIUM to it },
                        row.high?.let { EffortLevel.HIGH to it },
                    ).toMap()
                    VitalityDay(LocalDate.parse(row.day), row.points, levels)
                }
            val origin = used.minOf { it.first.ordinal }.let { HealthOrigin.entries[it] }
            return HealthData(
                origin, zone, used.maxOf { it.second },
                days, sleep, series(HealthMetric.HEART_RATE), series(HealthMetric.SPO2), series(HealthMetric.STRESS), vit,
            )
        }
    }
}
