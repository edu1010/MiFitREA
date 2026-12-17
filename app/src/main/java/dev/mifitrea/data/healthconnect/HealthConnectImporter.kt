package dev.mifitrea.data.healthconnect

import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.TimeInterval
import java.time.Instant
import java.time.ZoneId

data class ImportOptions(
    /** Apps de origen aceptadas, por ejemplo el paquete de Mi Fitness. El resto se ignora. */
    val allowedOrigins: Set<String>,
    /** Importar rutas sólo si el usuario lo ha activado. Desactivado por defecto. */
    val includeRoutes: Boolean = false,
    /** Zona para sesiones sin desplazamiento horario declarado. */
    val defaultZone: ZoneId,
)

sealed interface ImportResult {
    /**
     * Lectura completa de la ventana. Sólo aquí existe [checkpoint]: el llamante puede avanzar su marca
     * hasta ese instante después de guardar [workouts].
     */
    data class Completed(
        val workouts: List<ImportedWorkout>,
        val rejected: List<Rejection>,
        val skippedOtherOrigins: Int,
        val checkpoint: Instant,
    ) : ImportResult

    /** Falta el permiso de ejercicio. No se ha leído nada. */
    data class PermissionMissing(val missing: Set<HcPermission>) : ImportResult

    /** Se retiró un permiso a mitad de lectura. Se descarta lo leído y no hay avance. */
    data class Revoked(val missing: Set<HcPermission>) : ImportResult
}

/**
 * Lee una ventana de tiempo de Health Connect y la normaliza al dominio. No guarda nada.
 * La persistencia y la marca de sincronización corresponden al motor común.
 *
 * Cancelación: la CancellationException de la corrutina se propaga sin convertirse en resultado,
 * de modo que no existe ningún [ImportResult.Completed] ni avance de marca.
 */
class HealthConnectImporter(private val gateway: HealthRecordsGateway) {

    suspend fun import(window: TimeInterval, options: ImportOptions): ImportResult {
        val granted = gateway.grantedPermissions()
        if (HcPermission.READ_EXERCISE !in granted) {
            return ImportResult.PermissionMissing(setOf(HcPermission.READ_EXERCISE))
        }
        val metrics = HcMetric.entries.filter { it.permission in granted }.toSet()
        val workouts = mutableListOf<ImportedWorkout>()
        val rejected = mutableListOf<Rejection>()
        val skipped = mutableSetOf<String>()
        try {
            val seenTokens = mutableSetOf<String>()
            var token: String? = null
            do {
                val page = gateway.readSessions(window, token)
                for (s in page.items) {
                    val origin = s.metadata.dataOrigin
                    if (origin !in options.allowedOrigins) {
                        skipped += s.metadata.id
                        continue
                    }
                    val associated = if (metrics.isEmpty() || !s.end.isAfter(s.start)) HcAssociatedRecords()
                    else gateway.readAssociated(TimeInterval(s.start, s.end), origin, metrics)
                    val route = resolveRoute(s, options, granted)
                    when (val r = WorkoutNormalizer.normalize(s, associated, granted, route, options.defaultZone)) {
                        is NormalizeResult.Ok -> workouts += r.workout
                        is NormalizeResult.Rejected -> rejected += r.rejection
                    }
                }
                token = page.nextPageToken
                check(token == null || seenTokens.add(token)) { "paginación repetida" }
            } while (token != null)
        } catch (e: HcPermissionRevokedException) {
            return ImportResult.Revoked(e.missing)
        }
        return ImportResult.Completed(
            workouts = VersionReconciler.collapse(workouts),
            rejected = rejected.distinct(),
            skippedOtherOrigins = skipped.size,
            checkpoint = window.end,
        )
    }

    private suspend fun resolveRoute(s: HcExerciseSession, o: ImportOptions, granted: Set<HcPermission>): RouteResolution =
        when {
            s.route == HcRouteResult.NoData -> RouteResolution.Absent
            !o.includeRoutes -> RouteResolution.Omitted
            HcPermission.READ_EXERCISE_ROUTES !in granted -> RouteResolution.NotGranted
            else -> when (val r = s.route as? HcRouteResult.Data ?: gateway.requestRoute(s.metadata.id)) {
                is HcRouteResult.Data -> RouteResolution.Loaded(r.points)
                else -> RouteResolution.Denied
            }
        }
}

/** Qué hacer con una sesión importada frente a lo ya guardado. Lo aplica el motor común. */
sealed interface Reconciliation {
    val workout: ImportedWorkout

    data class New(override val workout: ImportedWorkout) : Reconciliation
    data class Updated(override val workout: ImportedWorkout, val previous: SourceVersion) : Reconciliation
    data class Unchanged(override val workout: ImportedWorkout) : Reconciliation
    /** Llega una versión anterior a la guardada: se ignora. */
    data class Stale(override val workout: ImportedWorkout, val stored: SourceVersion) : Reconciliation
}

object VersionReconciler {
    /** Una sola entrada por clave, la de versión mayor. */
    fun collapse(batch: List<ImportedWorkout>): List<ImportedWorkout> =
        batch.groupBy { it.key }.values.map { same -> same.maxWith(compareBy { it.version }) }

    fun reconcile(batch: List<ImportedWorkout>, stored: (SessionKey) -> SourceVersion?): List<Reconciliation> =
        collapse(batch).map { w ->
            val known = stored(w.key)
            when {
                known == null -> Reconciliation.New(w)
                w.version > known -> Reconciliation.Updated(w, known)
                w.version == known -> Reconciliation.Unchanged(w)
                else -> Reconciliation.Stale(w, known)
            }
        }
}
