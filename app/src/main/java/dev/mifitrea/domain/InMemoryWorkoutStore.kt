package dev.mifitrea.domain

/**
 * Almacén en memoria para pruebas y modo demostración. Referencia de comportamiento para la
 * implementación Room: mismas claves, misma atomicidad (copia y sustitución completa en commit).
 */
class InMemoryWorkoutStore : WorkoutStore {
    private var sessions = linkedMapOf<SessionKey, WorkoutSession>()
    private var pendingByKey = mapOf<SessionKey, List<SessionFragment>>()
    private var states = mapOf<String, SyncState>()

    /** Si es true, el siguiente commit falla sin aplicar nada (simula un error de escritura). */
    var failNextCommit = false
    var commits = 0; private set

    private val lock = Any()

    override suspend fun get(key: SessionKey) = synchronized(lock) { sessions[key] }
    override suspend fun all() = synchronized(lock) { sessions.values.toList() }
    override suspend fun pending(key: SessionKey) = synchronized(lock) { pendingByKey[key].orEmpty() }
    override suspend fun pendingKeys(sourceId: String) = synchronized(lock) { pendingByKey.keys.filter { it.sourceId == sourceId }.toSet() }
    override suspend fun syncState(sourceId: String) = synchronized(lock) { states[sourceId] }

    override suspend fun commit(tx: StoreTransaction): Unit = synchronized(lock) {
        if (failNextCommit) { failNextCommit = false; throw IllegalStateException("fallo simulado de escritura") }
        val s = LinkedHashMap(sessions); tx.upserts.forEach { s[it.key] = it }
        val p = pendingByKey.toMutableMap()
        tx.pending.forEach { (k, v) -> if (v.isEmpty()) p.remove(k) else p[k] = v }
        val st = tx.syncState?.let { states + (it.sourceId to it) } ?: states
        sessions = s; pendingByKey = p; states = st; commits += 1
    }
}
