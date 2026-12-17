package dev.mifitrea.data.local

import dev.mifitrea.data.healthconnect.HcMetric
import dev.mifitrea.data.healthconnect.ImportNote
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.ImportedWorkout
import dev.mifitrea.data.healthconnect.MI_FITNESS_PACKAGE
import dev.mifitrea.data.healthconnect.NoteKind
import dev.mifitrea.data.healthconnect.SourceVersion
import dev.mifitrea.data.healthconnect.VersionReconciler
import dev.mifitrea.data.healthconnect.WorkoutNormalizer
import dev.mifitrea.domain.Completeness
import dev.mifitrea.domain.CrossSourceMatcher
import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.FragmentKind
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.SyncState
import dev.mifitrea.domain.WorkoutSession
import java.time.Instant

/*
 * Confirmación explícita de una importación de Health Connect (vía B1) ya revisada en la vista previa.
 *
 * Contrato (para integración):
 *  - Sólo se llama tras una elección explícita del usuario; [selected] es esa elección. Vacío = no se escribe nada.
 *  - Un lote corresponde a una única app de origen, y esa app tiene que ser Mi Fitness ([MI_FITNESS_PACKAGE]).
 *    Un lote con varios orígenes u otro origen se rechaza entero (REFUSED) sin escribir.
 *  - Cada clave seleccionada se valida: presente en el lote, procedencia IMPORTED (nunca DEMO ni DIRECT), fuente
 *    coherente con su origen e intermediario Health Connect, sin ruta (esta entrega no guarda coordenadas) y
 *    convertible a filas. Las demás se informan en [ImportCommitResult.refused] sin escribirse.
 *  - Por clave se guardan versión de origen, paquete, intermediario, código de deporte original y avisos (enumerados,
 *    sin texto libre ni datos del dispositivo).
 *  - Versiones: nueva → crea; mayor → actualiza; igual → sin cambios salvo que la relectura aporte métricas que
 *    antes faltaban (nunca pierde una ya guardada); menor → se ignora (stale) y no se toca lo guardado.
 *  - Una sesión que ya trae duplicateOf se rechaza (PRESET_DUPLICATE): los enlaces sólo los decide el almacén.
 *  - Relectura con menos permisos: una métrica marcada METRIC_NOT_GRANTED conserva el valor válido ya guardado si el
 *    intervalo de la sesión no ha cambiado. Se registra en retainedMetrics. Si la energía resultante fuera
 *    incoherente (activa > total), no se conserva la energía.
 *  - Coincidencias entre fuentes: CrossSourceMatcher sobre todo lo guardado más el lote. La importada nunca se suma
 *    dos veces: queda enlazada con duplicateOf, o se informa conflicto sin marcar ninguna.
 *  - Marca (SyncState de la fuente hc:<origen>, confirmedCursor = checkpoint ISO-8601) sólo avanza si se guardó el
 *    lote entero: todo seleccionado, sin rechazos del lector, sin claves refutadas, sin sesiones parciales, y el
 *    checkpoint es posterior a la marca guardada. Lote, procedencia y marca van en una sola transacción.
 *
 * Límites conocidos:
 *  - Una ventana sin entrenamientos no avanza la marca (no hay selección que confirmar).
 *  - skippedOtherOrigins no bloquea: son apps que el usuario no eligió y tienen su propia marca.
 *  - Una sesión borrada en Health Connect no se borra aquí; el lector no informa bajas.
 *  - Si cambia el intervalo de una sesión, las métricas no concedidas en la relectura quedan ausentes.
 *  - No se conserva el dispositivo declarado por el origen (texto libre); sólo el código de deporte y avisos.
 */

/** Resultado global de una confirmación. */
enum class ImportCommitStatus {
    /** Todo el lote se guardó y la marca avanzó (o ya estaba en ese punto o después). */
    COMPLETED,
    /** Se guardó lo seleccionado y válido; la marca no avanza ([ImportCommitResult.blockers]). */
    PARTIAL,
    /** Selección vacía: no se escribe nada. */
    NOTHING_SELECTED,
    /** Lote no aceptado o ninguna clave seleccionada válida: no se escribe nada. */
    REFUSED,
    /** Error de almacenamiento: transacción deshecha, nada cambia. */
    FAILED,
}

/** Rechazo del lote completo. */
enum class BatchRefusal { MIXED_ORIGINS, ORIGIN_NOT_ALLOWED }

/** Motivo por el que una clave seleccionada no se guarda. */
enum class KeyRefusal {
    NOT_IN_BATCH,
    /** Procedencia DEMO o DIRECT: esta vía sólo guarda importaciones. */
    NOT_IMPORTED,
    /** Llega ya marcada como duplicada (duplicateOf): el lote no puede decidir enlaces; la vista previa la excluye. */
    PRESET_DUPLICATE,
    /** Fuente, intermediario u origen no coinciden con la app del lote, o choca con lo guardado. */
    SOURCE_INCOHERENT,
    /** Trae coordenadas; esta entrega no las importa. */
    ROUTE_NOT_ALLOWED,
    INVALID,
}

/** Motivo por el que la marca no avanza. */
enum class CheckpointBlocker {
    NOTHING_SELECTED, UNSELECTED_SESSIONS, BATCH_REJECTIONS, REFUSED_KEYS, INCOMPLETE_SESSIONS,
    /** La marca guardada ya es igual o posterior: no retrocede. */
    CHECKPOINT_NOT_NEWER,
    CURSOR_UNREADABLE, BATCH_REFUSED, STORE_FAILED,
}

/**
 * Recuentos y claves; ningún valor medido, coordenada ni texto de excepción. Los recuentos se refieren a claves
 * del lote seleccionadas y aceptadas.
 */
data class ImportCommitResult(
    val status: ImportCommitStatus,
    val created: Int = 0,
    val updated: Int = 0,
    val unchanged: Int = 0,
    /** Versión anterior a la guardada: se ignora. */
    val stale: Int = 0,
    /** Sesiones guardadas que conservan alguna métrica de una lectura anterior. */
    val retainedMetricSessions: Int = 0,
    /** Sesiones del lote que han quedado enlazadas como duplicadas de otra fuente preferida. */
    val linkedAsDuplicate: Int = 0,
    /** Conflictos entre fuentes que afectan a claves del lote; ninguna sesión se marca. */
    val crossSourceConflicts: List<CrossSourceMatcher.Conflict> = emptyList(),
    val unselected: Int = 0,
    val batchRejected: Int = 0,
    val skippedOtherOrigins: Int = 0,
    val refused: Map<SessionKey, KeyRefusal> = emptyMap(),
    val batchRefusal: BatchRefusal? = null,
    val checkpointAdvanced: Boolean = false,
    /** Marca guardada tras la llamada (la nueva si avanzó). */
    val checkpoint: Instant? = null,
    val blockers: Set<CheckpointBlocker> = emptySet(),
)

/** Procedencia guardada de una sesión importada. */
data class ImportProvenance(
    val key: SessionKey,
    val origin: String,
    val intermediary: String,
    val version: SourceVersion,
    val rawExerciseType: Int,
    val notes: Set<ImportNote>,
    val retainedMetrics: Set<HcMetric>,
    val confirmedAt: Instant,
)

/** Decisión pura sobre un lote, antes de tocar la base. */
internal object ImportCommitPlanner {

    class Validation(
        val origin: String?,
        val batchRefusal: BatchRefusal?,
        val accepted: List<ImportedWorkout>,
        val refused: Map<SessionKey, KeyRefusal>,
        val unselected: Int,
    )

    /** Validación sin acceso a la base, salvo [storedSource] para detectar choques de fuente. */
    fun validate(
        batch: ImportResult.Completed,
        selected: Set<SessionKey>,
        storedSource: (SessionKey) -> Source?,
    ): Validation {
        val collapsed = VersionReconciler.collapse(batch.workouts)
        val byKey = collapsed.associateBy { it.key }
        val origins = collapsed.map { it.origin }.toSet()
        val batchRefusal = when {
            origins.size > 1 -> BatchRefusal.MIXED_ORIGINS
            origins.isNotEmpty() && origins.single() != MI_FITNESS_PACKAGE -> BatchRefusal.ORIGIN_NOT_ALLOWED
            else -> null
        }
        val unselected = byKey.keys.count { it !in selected }
        if (batchRefusal != null) return Validation(null, batchRefusal, emptyList(), emptyMap(), unselected)
        val expectedSource = WorkoutNormalizer.sourceFor(MI_FITNESS_PACKAGE)
        val refused = linkedMapOf<SessionKey, KeyRefusal>()
        val accepted = mutableListOf<ImportedWorkout>()
        for (key in selected.sortedWith(compareBy({ it.sourceId }, { it.externalId }))) {
            val w = byKey[key]
            val reason = when {
                w == null -> KeyRefusal.NOT_IN_BATCH
                w.session.source.provenance != Provenance.IMPORTED -> KeyRefusal.NOT_IMPORTED
                w.origin != MI_FITNESS_PACKAGE || w.session.source != expectedSource || w.key.sourceId != expectedSource.id ->
                    KeyRefusal.SOURCE_INCOHERENT
                storedSource(key)?.let { it != expectedSource } == true -> KeyRefusal.SOURCE_INCOHERENT
                w.session.duplicateOf != null -> KeyRefusal.PRESET_DUPLICATE
                w.session.route != null -> KeyRefusal.ROUTE_NOT_ALLOWED
                !convertible(w.session) -> KeyRefusal.INVALID
                else -> null
            }
            if (reason != null || w == null) refused[key] = reason ?: KeyRefusal.NOT_IN_BATCH else accepted += w
        }
        return Validation(MI_FITNESS_PACKAGE.takeIf { origins.isNotEmpty() }, null, accepted, refused, unselected)
    }

    private fun convertible(s: WorkoutSession): Boolean =
        try { Mapping.toRows(s); true } catch (_: IllegalArgumentException) { false } catch (_: IllegalStateException) { false }

    /** Candidato a guardar: la sesión entrante con las métricas no concedidas recuperadas de [stored] si procede. */
    fun withRetained(w: ImportedWorkout, stored: WorkoutSession?, sameVersion: Boolean): Pair<WorkoutSession, Set<HcMetric>> {
        val incoming = w.session.copy(duplicateOf = null)
        if (stored == null || stored.interval != incoming.interval) return incoming to emptySet()
        // Misma versión: el registro no ha cambiado en origen, así que toda métrica que falte ahora (permiso retirado
        // o lectura más pobre) conserva la ya guardada. Versión nueva: sólo las no concedidas.
        val notGranted = if (sameVersion) HcMetric.entries.toSet()
        else w.notes.filter { it.kind == NoteKind.METRIC_NOT_GRANTED }.mapNotNull { it.metric }.toSet()
        if (notGranted.isEmpty()) return incoming to emptySet()

        val retained = mutableSetOf<HcMetric>()
        var totals = incoming.totals
        fun <T : Any> pick(m: HcMetric, now: T?, before: T?): T? =
            if (m in notGranted && now == null && before != null) before.also { retained += m } else now

        totals = totals.copy(
            distanceM = pick(HcMetric.DISTANCE, totals.distanceM, stored.totals.distanceM),
            steps = pick(HcMetric.STEPS, totals.steps, stored.totals.steps),
        )
        val energyRetained = mutableSetOf<HcMetric>()
        val active = if (HcMetric.ACTIVE_ENERGY in notGranted && totals.energy.activeKcal == null && stored.totals.energy.activeKcal != null) {
            energyRetained += HcMetric.ACTIVE_ENERGY; stored.totals.energy.activeKcal
        } else totals.energy.activeKcal
        val total = if (HcMetric.TOTAL_ENERGY in notGranted && totals.energy.totalKcal == null && stored.totals.energy.totalKcal != null) {
            energyRetained += HcMetric.TOTAL_ENERGY; stored.totals.energy.totalKcal
        } else totals.energy.totalKcal
        if (active == null || total == null || active <= total) {
            totals = totals.copy(energy = Energy(active, total)); retained += energyRetained
        }

        val samples = incoming.samples.toMutableList()
        for ((metric, type) in SERIES) {
            if (metric in notGranted && samples.none { it.type == type }) {
                stored.series(type)?.let { samples += it; retained += metric }
            }
        }
        if (retained.isEmpty()) return incoming to emptySet()
        val received = if (samples.isNotEmpty()) incoming.received + FragmentKind.SAMPLES else incoming.received
        return incoming.copy(totals = totals, samples = samples, received = received) to retained
    }

    private val SERIES = listOf(HcMetric.HEART_RATE to SampleType.HEART_RATE, HcMetric.SPEED to SampleType.SPEED)

    fun blockersFor(
        batch: ImportResult.Completed,
        v: Validation,
        selected: Set<SessionKey>,
        persisted: List<WorkoutSession>,
    ): Set<CheckpointBlocker> = buildSet {
        if (selected.isEmpty()) add(CheckpointBlocker.NOTHING_SELECTED)
        if (v.unselected > 0) add(CheckpointBlocker.UNSELECTED_SESSIONS)
        if (batch.rejected.isNotEmpty()) add(CheckpointBlocker.BATCH_REJECTIONS)
        if (v.refused.isNotEmpty()) add(CheckpointBlocker.REFUSED_KEYS)
        if (persisted.any { it.completeness == Completeness.PARTIAL }) add(CheckpointBlocker.INCOMPLETE_SESSIONS)
    }

    /** null = marca ilegible; un cursor ausente equivale a no haber avanzado nunca. */
    fun cursorInstant(state: SyncState?): Result<Instant?> =
        state?.confirmedCursor?.let { runCatching { Instant.parse(it) } } ?: Result.success(null)

    // ---------- codificación de la procedencia ----------

    fun notesText(notes: Set<ImportNote>): String =
        notes.map { n -> n.metric?.let { "${n.kind.name}:${it.name}" } ?: n.kind.name }.sorted().joinToString(",")

    fun parseNotes(text: String): Set<ImportNote> =
        text.split(',').filter { it.isNotBlank() }.map { part ->
            val (kind, metric) = part.split(':').let { it[0] to it.getOrNull(1) }
            ImportNote(NoteKind.valueOf(kind), metric?.let { HcMetric.valueOf(it) })
        }.toSet()

    fun metricsText(m: Set<HcMetric>) = m.sortedBy { it.ordinal }.joinToString(",") { it.name }
    fun parseMetrics(text: String) = text.split(',').filter { it.isNotBlank() }.map { HcMetric.valueOf(it) }.toSet()

    fun provenanceRow(w: ImportedWorkout, retained: Set<HcMetric>, at: Instant) = ImportProvenanceEntity(
        sourceId = w.key.sourceId, externalId = w.key.externalId,
        origin = w.origin, intermediary = WorkoutNormalizer.INTERMEDIARY,
        versionModifiedS = w.version.lastModified.epochSecond, versionModifiedNano = w.version.lastModified.nano,
        clientVersion = w.version.clientVersion,
        rawExerciseType = w.rawExerciseType,
        notes = notesText(w.notes),
        retainedMetrics = metricsText(retained),
        confirmedAtS = at.epochSecond, confirmedAtNano = at.nano,
    )

    fun toDomain(e: ImportProvenanceEntity) = ImportProvenance(
        key = SessionKey(e.sourceId, e.externalId),
        origin = e.origin,
        intermediary = e.intermediary,
        version = SourceVersion(Instant.ofEpochSecond(e.versionModifiedS, e.versionModifiedNano.toLong()), e.clientVersion),
        rawExerciseType = e.rawExerciseType,
        notes = parseNotes(e.notes),
        retainedMetrics = parseMetrics(e.retainedMetrics),
        confirmedAt = Instant.ofEpochSecond(e.confirmedAtS, e.confirmedAtNano.toLong()),
    )

    fun version(e: ImportProvenanceEntity) =
        SourceVersion(Instant.ofEpochSecond(e.versionModifiedS, e.versionModifiedNano.toLong()), e.clientVersion)
}
