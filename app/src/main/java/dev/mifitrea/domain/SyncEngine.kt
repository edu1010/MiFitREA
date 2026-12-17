package dev.mifitrea.domain

import java.time.Clock
import kotlin.coroutines.cancellation.CancellationException

enum class SyncStatus { COMPLETED, PARTIAL, FAILED }

enum class RejectCause { FOREIGN_SOURCE, INVALID }

/** Fragmento descartado. Sólo lleva clave, tipo y causa: ningún valor medido ni texto de excepción. */
data class Rejection(val key: SessionKey, val kind: FragmentKind, val cause: RejectCause)

data class SyncReport(
    val status: SyncStatus,
    val created: Int = 0,
    val updated: Int = 0,
    val unchanged: Int = 0,
    /** Sesiones de la fuente a las que aún les falta algún fragmento anunciado, más claves sólo con fragmentos sueltos. */
    val partial: Set<SessionKey> = emptySet(),
    val sampleConflicts: List<SampleConflict> = emptyList(),
    val crossSourceConflicts: List<CrossSourceMatcher.Conflict> = emptyList(),
    val rejected: List<Rejection> = emptyList(),
    val confirmedCursor: String? = null,
    val error: SyncError? = null,
)

/**
 * Orquesta una sincronización por páginas.
 *
 * Garantías:
 *  - Antes de leer, reintenta confirmar al dispositivo un cursor que quedó sin confirmar.
 *  - Datos, cursor y marca de confirmación pendiente ([SyncState.unacknowledgedCursor]) se persisten en una sola
 *    transacción; acknowledge se llama sólo después. Si acknowledge falla, se cancela o el proceso muere, la marca
 *    ya está guardada y la siguiente sincronización la reintenta. La marca se limpia en la siguiente escritura de
 *    estado; por eso acknowledge puede repetirse con un cursor ya confirmado y debe ser idempotente.
 *  - El cursor NO avanza si la página tiene fragmentos rechazados, ni en la última página si quedan
 *    sesiones incompletas o fragmentos sin resumen de esta fuente: la siguiente sincronización relee esa página.
 *    Los fragmentos sin resumen se cuentan con los ya guardados (de páginas o sincronizaciones anteriores, también
 *    tras reabrir la base) superpuestos con el lote en curso; nunca se mezclan claves de otra fuente.
 *    Lo válido de esa página sí se guarda; la relectura es idempotente.
 *  - Un corte (Interrupted) guarda lo recibido como parcial y mantiene el cursor confirmado.
 *  - Si la escritura falla no se avanza el cursor ni se confirma al dispositivo.
 *  - Una página con hasMore que no cambia el cursor detiene el bucle (CURSOR_STALLED); hay un límite de páginas.
 *  - lastCompletedAt sólo cambia cuando todo se leyó, se guardó, se confirmó y no quedan incompletas. Si falla la
 *    escritura final de lastCompletedAt el informe es PARTIAL con STORE_FAILED, nunca COMPLETED: los datos y el
 *    cursor ya están guardados y confirmados, y la siguiente sincronización relee desde ese cursor sin duplicar.
 *  - CancellationException se propaga siempre. Sólo se persisten códigos [SyncError], nunca mensajes.
 *
 * Límites:
 *  - Si un fragmento anunciado nunca llega, la fuente queda en PARTIAL y relee la última página en cada intento;
 *    el adaptador debe declarar expectedExtra sólo con lo que realmente enviará.
 *  - Si las piezas de una sesión se reparten en páginas intermedias ya confirmadas y falta una al final, la
 *    fuente queda PARTIAL (se detecta aunque la última página llegue vacía), pero la relectura sólo cubre la
 *    última página: la pieza que falte tiene que reenviarla el adaptador. El adaptador decide el corte de páginas.
 *  - Un fallo de acknowledge deja la sesión guardada y el cursor local avanzado; el dispositivo puede reenviar
 *    los datos, que se absorben sin duplicar.
 *  - Registrar el error tras un fallo (lastError) es un intento: si esa escritura también falla, el informe sigue
 *    siendo no completado pero el código puede no quedar guardado.
 *  - Unos pendientes guardados para una clave que ya tiene sesión (estado que este motor no produce) se cuentan
 *    como parciales y bloquean el avance final hasta revisarlos.
 */
class SyncEngine(
    private val store: WorkoutStore,
    private val matcher: CrossSourceMatcher = CrossSourceMatcher(),
    private val clock: Clock = Clock.systemUTC(),
    private val maxPages: Int = 10_000,
) {
    suspend fun sync(source: WorkoutSource): SyncReport {
        val id = source.source.id
        var state = (store.syncState(id) ?: SyncState(id)).copy(lastAttemptAt = clock.instant())
        var acc = SyncReport(SyncStatus.COMPLETED, confirmedCursor = state.confirmedCursor)

        suspend fun stop(status: SyncStatus, error: SyncError): SyncReport {
            state = state.copy(lastError = error)
            runCatchingStore { store.commit(StoreTransaction(syncState = state)) }
            return acc.copy(status = status, error = error, confirmedCursor = state.confirmedCursor)
        }

        state.unacknowledgedCursor?.let { pendingAck ->
            if (!acknowledge(source, pendingAck)) return stop(SyncStatus.PARTIAL, SyncError.ACK_FAILED)
            state = state.copy(unacknowledgedCursor = null)
        }

        repeat(maxPages) {
            val result = try { source.fetch(state.confirmedCursor) } catch (e: CancellationException) { throw e } catch (_: Exception) {
                return stop(if (acc.created + acc.updated > 0) SyncStatus.PARTIAL else SyncStatus.FAILED, SyncError.FETCH_FAILED)
            }
            when (result) {
                is FetchResult.Interrupted -> {
                    val (page, _) = applyOrNull(source.source, result.fragments, state.copy(lastError = result.reason))
                        ?: return stop(SyncStatus.FAILED, SyncError.STORE_FAILED)
                    state = state.copy(lastError = result.reason)
                    acc = acc.plus(page)
                    return acc.copy(status = SyncStatus.PARTIAL, error = result.reason, confirmedCursor = state.confirmedCursor)
                }
                is FetchResult.Page -> {
                    if (result.hasMore && result.cursor == state.confirmedCursor) return stop(SyncStatus.PARTIAL, SyncError.CURSOR_STALLED)
                    // Se decide el avance con lo que quedaría tras aplicar la página.
                    val decide: (SyncReport) -> SyncError? = { p ->
                        when {
                            p.rejected.isNotEmpty() -> SyncError.REJECTED_FRAGMENTS
                            !result.hasMore && p.partial.isNotEmpty() -> SyncError.INCOMPLETE_SESSIONS
                            else -> null
                        }
                    }
                    val (page, blocker) = applyOrNull(source.source, result.fragments, state, result.cursor, !result.hasMore, decide)
                        ?: return stop(SyncStatus.FAILED, SyncError.STORE_FAILED)
                    acc = acc.plus(page)
                    if (blocker != null) {
                        state = state.copy(lastError = blocker)
                        return acc.copy(status = SyncStatus.PARTIAL, error = blocker, confirmedCursor = state.confirmedCursor)
                    }
                    // Igual que lo guardado: cursor nuevo y confirmación pendiente.
                    state = state.copy(confirmedCursor = result.cursor, lastError = null, unacknowledgedCursor = result.cursor)
                    acc = acc.copy(confirmedCursor = result.cursor)
                    if (!acknowledge(source, result.cursor)) return stop(SyncStatus.PARTIAL, SyncError.ACK_FAILED)
                    // Confirmado: la marca se limpia con la siguiente escritura de estado.
                    state = state.copy(unacknowledgedCursor = null)
                    if (!result.hasMore) {
                        val done = state.copy(lastCompletedAt = clock.instant())
                        if (!runCatchingStore { store.commit(StoreTransaction(syncState = done)) }) {
                            return stop(SyncStatus.PARTIAL, SyncError.STORE_FAILED)
                        }
                        return acc
                    }
                }
            }
        }
        return stop(SyncStatus.PARTIAL, SyncError.TOO_MANY_PAGES)
    }

    private suspend fun acknowledge(source: WorkoutSource, cursor: String): Boolean =
        try { source.acknowledge(cursor); true } catch (e: CancellationException) { throw e } catch (_: Exception) { false }

    private suspend fun runCatchingStore(block: suspend () -> Unit): Boolean =
        try { block(); true } catch (e: CancellationException) { throw e } catch (_: Exception) { false }

    /**
     * Aplica una página y la persiste en una transacción. Si [advanceTo] no es null y [decide] no devuelve
     * bloqueo, la misma transacción guarda el nuevo cursor. Devuelve null si la escritura falla.
     */
    private suspend fun applyOrNull(
        src: Source,
        fragments: List<SessionFragment>,
        state: SyncState,
        advanceTo: String? = null,
        last: Boolean = false,
        decide: (SyncReport) -> SyncError? = { null },
    ): Pair<SyncReport, SyncError?>? {
        val touched = linkedMapOf<SessionKey, WorkoutSession>()
        val original = mutableMapOf<SessionKey, WorkoutSession?>()
        val pending = mutableMapOf<SessionKey, MutableList<SessionFragment>>()
        val conflicts = mutableListOf<SampleConflict>()
        val rejected = mutableListOf<Rejection>()

        for (f in fragments) {
            if (f.key.sourceId != src.id) { rejected += Rejection(f.key, f.kind, RejectCause.FOREIGN_SOURCE); continue }
            val current = touched[f.key] ?: store.get(f.key).also { original.putIfAbsent(f.key, it) }
            try {
                val r = when {
                    current != null -> SessionAssembler.apply(current, f)
                    f is SessionFragment.Summary -> {
                        val waiting = pending[f.key] ?: store.pending(f.key)
                        SessionAssembler.fromSummary(f, waiting).also { pending[f.key] = mutableListOf() }
                    }
                    else -> {
                        val list = pending.getOrPut(f.key) { store.pending(f.key).toMutableList() }
                        if (f !in list) list += f
                        null
                    }
                }
                if (r != null) { touched[f.key] = r.session; conflicts += r.conflicts }
            } catch (_: IllegalArgumentException) {
                rejected += Rejection(f.key, f.kind, RejectCause.INVALID)
            }
        }

        val before = store.all().associateBy { it.key }
        val resolution = matcher.resolve((before + touched).values.toList())
        val upserts = resolution.sessions.filter { before[it.key] != it }
        // Pendientes de esta fuente ya guardados, superpuestos con el lote: una clave del lote con lista vacía se
        // consumió con su resumen; con lista no vacía sigue pendiente. [pending] sólo contiene claves de [src].
        val orphanKeys = (store.pendingKeys(src.id) - pending.keys) + pending.filterValues { it.isNotEmpty() }.keys
        val partial = resolution.sessions
            .filter { it.key.sourceId == src.id && it.completeness == Completeness.PARTIAL }
            .map { it.key }.toSet() + orphanKeys

        var created = 0; var updated = 0; var unchanged = 0
        for ((k, s) in touched) {
            val old = original[k]
            when { old == null -> created++; old != s -> updated++; else -> unchanged++ }
        }
        val report = SyncReport(
            status = SyncStatus.COMPLETED, created = created, updated = updated, unchanged = unchanged,
            partial = partial, sampleConflicts = conflicts, crossSourceConflicts = resolution.conflicts, rejected = rejected,
        )
        val blocker = decide(report)
        val newState = if (advanceTo != null && blocker == null) state.copy(confirmedCursor = advanceTo, lastError = null, unacknowledgedCursor = advanceTo)
            else if (blocker != null) state.copy(lastError = blocker) else state
        val ok = runCatchingStore {
            store.commit(StoreTransaction(upserts = upserts, pending = pending.mapValues { it.value.toList() }, syncState = newState))
        }
        return if (ok) report to blocker else null
    }

    private fun SyncReport.plus(o: SyncReport) = copy(
        created = created + o.created, updated = updated + o.updated, unchanged = unchanged + o.unchanged,
        partial = o.partial, sampleConflicts = sampleConflicts + o.sampleConflicts,
        crossSourceConflicts = o.crossSourceConflicts, rejected = rejected + o.rejected,
    )
}
