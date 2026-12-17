package dev.mifitrea.domain

import java.time.Instant

/**
 * Avance confirmado por fuente. [confirmedCursor] es opaco para el dominio (lo define el adaptador) y
 * sólo cambia en la misma transacción que persiste los datos leídos hasta él.
 */
data class SyncState(
    val sourceId: String,
    val confirmedCursor: String? = null,
    val lastCompletedAt: Instant? = null,
    val lastAttemptAt: Instant? = null,
    /** Código del último problema; nunca texto libre de excepciones ni datos del dispositivo. */
    val lastError: SyncError? = null,
    /**
     * Cursor ya persistido cuya confirmación al dispositivo no consta como hecha. Se guarda en la misma transacción
     * que los datos y el cursor, antes de llamar a acknowledge, y se limpia en la siguiente escritura de estado
     * tras confirmar. Si la confirmación falla, se cancela o el proceso muere, se reintenta al empezar la siguiente
     * sincronización. Puede quedar con un cursor ya confirmado: por eso [WorkoutSource.acknowledge] es idempotente.
     */
    val unacknowledgedCursor: String? = null,
)

/** Causas de una sincronización no completada. Se persisten tal cual; la UI las traduce. */
enum class SyncError {
    FETCH_FAILED, CONNECTION_LOST, STORE_FAILED, ACK_FAILED, REJECTED_FRAGMENTS, INCOMPLETE_SESSIONS, CURSOR_STALLED, TOO_MANY_PAGES,
}

/** Cambios que el almacén aplica de forma atómica (en Room: una única @Transaction). */
data class StoreTransaction(
    /** Inserta o reemplaza por [WorkoutSession.key]. */
    val upserts: List<WorkoutSession> = emptyList(),
    /** Sustituye los fragmentos pendientes de cada clave; lista vacía = borrar. */
    val pending: Map<SessionKey, List<SessionFragment>> = emptyMap(),
    val syncState: SyncState? = null,
)

/**
 * Contrato de persistencia. La implementación Room debe:
 *  - usar (sourceId, externalId) como clave primaria o índice único de la sesión;
 *  - guardar instantes como epoch ms UTC, la zona como ZoneId.id, duraciones en segundos o ms;
 *  - guardar métricas ausentes como NULL, nunca 0;
 *  - aplicar [commit] completo o nada.
 */
interface WorkoutStore {
    suspend fun get(key: SessionKey): WorkoutSession?
    /** Todas las sesiones, también las marcadas como duplicadas. */
    suspend fun all(): List<WorkoutSession>
    suspend fun pending(key: SessionKey): List<SessionFragment>
    /** Claves con fragmentos pendientes (sin resumen) de [sourceId]; nunca de otra fuente. */
    suspend fun pendingKeys(sourceId: String): Set<SessionKey>
    suspend fun syncState(sourceId: String): SyncState?
    suspend fun commit(tx: StoreTransaction)
}

/** Resultado de una lectura de un adaptador (Bluetooth, importación, demo). */
sealed interface FetchResult {
    /** Lectura correcta hasta [cursor]. [hasMore] pide otra página. */
    data class Page(val fragments: List<SessionFragment>, val cursor: String, val hasMore: Boolean) : FetchResult
    /** Corte a mitad de lectura: se guarda lo recibido como parcial sin avanzar el cursor. */
    data class Interrupted(val fragments: List<SessionFragment>, val reason: SyncError = SyncError.CONNECTION_LOST) : FetchResult
}

/** Contrato de adquisición. Un adaptador por dispositivo o fuente. */
interface WorkoutSource {
    val source: Source
    /** Lee a partir de [after] (null = desde el principio). Debe tolerar relecturas. */
    suspend fun fetch(after: String?): FetchResult
    /**
     * Se llama sólo después de persistir los datos hasta [cursor] junto con [SyncState.unacknowledgedCursor]. Si la
     * fuente necesita confirmar al dispositivo, lo hace aquí.
     *
     * Requisito: debe ser idempotente. El motor puede llamarla más de una vez con el mismo cursor (reintento tras un
     * fallo, una cancelación, un cierre del proceso o un fallo al limpiar la marca), también cuando el dispositivo
     * ya la había recibido. Confirmar de nuevo un cursor ya confirmado no debe borrar ni descartar datos posteriores
     * a él. Si el dispositivo no lo admite, el adaptador debe detectar el duplicado y responder sin error.
     * Si lanza una excepción (salvo cancelación) el motor informa ACK_FAILED y reintenta en la siguiente sincronización.
     */
    suspend fun acknowledge(cursor: String) {}
}
