package dev.mifitrea.domain

import java.time.Duration

/**
 * Coincidencias entre fuentes distintas (p. ej. la misma caminata leída por Bluetooth y luego importada).
 *
 * Dentro de una misma fuente la identidad es sólo [SessionKey]: dos claves distintas son dos sesiones,
 * por parecidas que sean. Entre fuentes se compara deporte, inicio, fin y solapamiento:
 *  - SAME: ambos extremos dentro de [endpointTolerance] y solapamiento ≥ [sameOverlap] → se enlazan; la de
 *    menor prioridad queda con duplicateOf y no se vuelve a sumar.
 *  - CONFLICT: se solapan de forma relevante sin cumplir SAME → ninguna se marca; se informa para revisión.
 *  - DISTINCT: en otro caso, y siempre entre una sesión de demostración ([Provenance.DEMO]) y una real: los datos
 *    ficticios nunca marcan como duplicada una sesión real, ni se marcan por ella, ni generan conflictos con ella.
 */
class CrossSourceMatcher(
    private val priority: List<Provenance> = listOf(Provenance.DIRECT, Provenance.IMPORTED, Provenance.DEMO),
    private val endpointTolerance: Duration = Duration.ofSeconds(90),
    private val sameOverlap: Double = 0.9,
    private val conflictOverlap: Double = 0.5,
) {
    enum class Verdict { SAME, CONFLICT, DISTINCT }

    data class Conflict(val a: SessionKey, val b: SessionKey, val overlapRatio: Double)

    data class Resolution(val sessions: List<WorkoutSession>, val conflicts: List<Conflict>)

    fun compare(a: WorkoutSession, b: WorkoutSession): Verdict {
        if (a.key.sourceId == b.key.sourceId) return Verdict.DISTINCT
        if ((a.source.provenance == Provenance.DEMO) != (b.source.provenance == Provenance.DEMO)) return Verdict.DISTINCT
        val overlap = a.interval.overlap(b.interval)
        if (overlap.isZero) return Verdict.DISTINCT
        val longer = maxOf(a.elapsed, b.elapsed)
        val ratio = if (longer.isZero) 1.0 else overlap.toMillis().toDouble() / longer.toMillis()
        val close = Duration.between(a.interval.start, b.interval.start).abs() <= endpointTolerance &&
            Duration.between(a.interval.end, b.interval.end).abs() <= endpointTolerance
        return when {
            a.sport == b.sport && close && ratio >= sameOverlap -> Verdict.SAME
            ratio >= conflictOverlap -> Verdict.CONFLICT
            else -> Verdict.DISTINCT
        }
    }

    private fun rank(s: WorkoutSession) = priority.indexOf(s.source.provenance).let { if (it < 0) priority.size else it }

    /**
     * Recalcula duplicateOf para todo el conjunto. Determinista e idempotente: el resultado no depende
     * del orden de llegada ni de ejecuciones previas. Desempate por prioridad, luego por clave.
     */
    fun resolve(all: List<WorkoutSession>): Resolution {
        val ordered = all.map { it.copy(duplicateOf = null) }
            .sortedWith(compareBy<WorkoutSession>({ rank(it) }, { it.key.sourceId }, { it.key.externalId }))
        val canonical = mutableListOf<WorkoutSession>()
        val result = mutableListOf<WorkoutSession>()
        val conflicts = mutableListOf<Conflict>()
        for (s in ordered) {
            val match = canonical.firstOrNull { compare(it, s) == Verdict.SAME }
            if (match != null) { result += s.copy(duplicateOf = match.key); continue }
            canonical.filter { compare(it, s) == Verdict.CONFLICT }.forEach {
                val longer = maxOf(it.elapsed, s.elapsed).toMillis().coerceAtLeast(1)
                conflicts += Conflict(it.key, s.key, it.interval.overlap(s.interval).toMillis().toDouble() / longer)
            }
            canonical += s; result += s
        }
        return Resolution(result, conflicts)
    }
}
