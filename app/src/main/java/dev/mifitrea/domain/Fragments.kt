package dev.mifitrea.domain

import java.time.ZoneId

/**
 * Pieza de una sesión tal como la entrega un adaptador. Una sesión puede llegar en varios fragmentos
 * (resumen, muestras, ruta) y en cualquier orden. Reenviar un fragmento ya aplicado no cambia nada.
 */
sealed interface SessionFragment {
    val key: SessionKey
    val kind: FragmentKind

    data class Summary(
        override val key: SessionKey,
        val source: Source,
        val sport: Sport,
        val interval: TimeInterval,
        val zone: ZoneId,
        val pauses: Pauses = Pauses.Unknown,
        val totals: Totals = Totals(),
        val laps: List<Lap> = emptyList(),
        /** Fragmentos que el proveedor anuncia para esta sesión, además del resumen. */
        val expectedExtra: Set<FragmentKind> = emptySet(),
    ) : SessionFragment { override val kind get() = FragmentKind.SUMMARY }

    data class Samples(override val key: SessionKey, val series: SampleSeries) : SessionFragment {
        override val kind get() = FragmentKind.SAMPLES
    }

    data class RouteData(override val key: SessionKey, val route: Route) : SessionFragment {
        override val kind get() = FragmentKind.ROUTE
    }
}

/** Fragmentos de una sesión cuyo resumen todavía no ha llegado. */
data class PendingFragments(val key: SessionKey, val fragments: List<SessionFragment>)

/** Diferencia de una muestra o punto ya guardado con otro valor para el mismo instante. */
data class SampleConflict(val key: SessionKey, val type: SampleType, val existing: Sample, val incoming: Sample)

data class MergeResult(val session: WorkoutSession, val changed: Boolean, val conflicts: List<SampleConflict> = emptyList())

/**
 * Une fragmentos en una sesión. Reglas:
 *  - el resumen es la única fuente de totales; las muestras nunca se suman a los totales;
 *  - un resumen repetido sustituye al anterior (último gana) sin alterar muestras y ruta;
 *  - las muestras se unen por instante: los huecos se conservan y un instante repetido con otro valor
 *    conserva el guardado y se notifica como conflicto;
 *  - una ruta repetida sustituye a la anterior si es distinta;
 *  - aplicar el mismo fragmento dos veces es idempotente (changed = false).
 */
object SessionAssembler {

    fun fromSummary(s: SessionFragment.Summary, pending: List<SessionFragment> = emptyList()): MergeResult {
        var session = WorkoutSession(
            key = s.key, source = s.source, sport = s.sport, interval = s.interval, zone = s.zone,
            pauses = s.pauses, totals = s.totals, laps = s.laps,
            expected = setOf(FragmentKind.SUMMARY) + s.expectedExtra,
        )
        val conflicts = mutableListOf<SampleConflict>()
        for (f in pending) {
            val r = apply(session, f)
            session = r.session; conflicts += r.conflicts
        }
        return MergeResult(session, changed = true, conflicts = conflicts)
    }

    fun apply(session: WorkoutSession, f: SessionFragment): MergeResult {
        require(f.key == session.key) { "fragmento de otra sesión" }
        return when (f) {
            is SessionFragment.Summary -> {
                val next = session.copy(
                    source = f.source, sport = f.sport, interval = f.interval, zone = f.zone,
                    pauses = f.pauses, totals = f.totals, laps = f.laps,
                    expected = setOf(FragmentKind.SUMMARY) + f.expectedExtra,
                )
                MergeResult(next, next != session)
            }
            is SessionFragment.Samples -> mergeSeries(session, f.series)
            is SessionFragment.RouteData -> {
                val next = session.copy(route = f.route, received = session.received + FragmentKind.ROUTE)
                MergeResult(next, next != session)
            }
        }
    }

    private fun mergeSeries(session: WorkoutSession, incoming: SampleSeries): MergeResult {
        val current = session.series(incoming.type)
        val conflicts = mutableListOf<SampleConflict>()
        val merged = if (current == null) incoming else {
            val byTime = current.points.associateBy { it.time }.toMutableMap()
            for (p in incoming.points) {
                val old = byTime[p.time]
                if (old == null) byTime[p.time] = p
                else if (old.value != p.value) conflicts += SampleConflict(session.key, incoming.type, old, p)
            }
            SampleSeries(incoming.type, current.nominalPeriod ?: incoming.nominalPeriod, byTime.values.sortedBy { it.time })
        }
        val series = session.samples.filter { it.type != incoming.type } + merged
        val next = session.copy(samples = series.sortedBy { it.type.ordinal }, received = session.received + FragmentKind.SAMPLES)
        return MergeResult(next, next != session, conflicts)
    }
}
