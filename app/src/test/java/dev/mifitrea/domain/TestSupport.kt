package dev.mifitrea.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** Ejecuta código suspend que no se suspende realmente (almacén y fuentes en memoria). Sin kotlinx-coroutines. */
fun <T> runSync(block: suspend () -> T): T {
    var out: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { out = it })
    return checkNotNull(out) { "la corrutina se suspendió" }.getOrThrow()
}

fun madrid(text: String): Instant = LocalDateTime.parse(text).atZone(DemoSessions.MADRID).toInstant()

val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-01T09:00:00Z"), ZoneOffset.UTC)

/** Fuente programable: devuelve las respuestas en orden y anota cursores pedidos y confirmados. */
class ScriptedSource(
    override val source: Source,
    val script: MutableList<(String?) -> FetchResult>,
) : WorkoutSource {
    val requested = mutableListOf<String?>()
    val acknowledged = mutableListOf<String>()
    var failAcks = 0
    override suspend fun fetch(after: String?): FetchResult {
        requested += after
        check(script.isNotEmpty()) { "sin más respuestas" }
        return script.removeAt(0)(after)
    }
    override suspend fun acknowledge(cursor: String) {
        if (failAcks > 0) { failAcks--; throw IllegalStateException("ack perdido") }
        acknowledged += cursor
    }
}

fun summaryOf(s: WorkoutSession) = DemoSessions.fragments(s).first() as SessionFragment.Summary

/** Sesión mínima sintética. */
fun session(source: Source, id: String, sport: Sport, start: Instant, end: Instant, distanceM: Double? = null) =
    WorkoutSession(
        key = SessionKey(source.id, id), source = source, sport = sport,
        interval = TimeInterval(start, end), zone = DemoSessions.MADRID,
        pauses = Pauses.Documented(emptyList()), totals = Totals(distanceM = distanceM),
    )
