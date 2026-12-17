package dev.mifitrea.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Dos sesiones inventadas para el modo demostración (nivel A) y las pruebas.
 * No proceden de ningún registro real. La ruta de T02 es un trazado geométrico ficticio.
 */
object DemoSessions {
    val SOURCE = Source("demo", Provenance.DEMO)
    val MADRID: ZoneId = ZoneId.of("Europe/Madrid")

    private fun at(text: String): Instant = LocalDateTime.parse(text).atZone(MADRID).toInstant()

    /** T01 · Interior, 20 min transcurridos con una pausa de 2 min (18 min activos). Sin ruta. Pulso con un hueco. */
    val t01: WorkoutSession = run {
        val start = at("2026-11-10T18:00:00"); val end = at("2026-11-10T18:20:00")
        val pause = TimeInterval(at("2026-11-10T18:08:00"), at("2026-11-10T18:10:00"))
        val gap = TimeInterval(at("2026-11-10T18:12:00"), at("2026-11-10T18:13:30"))
        val hr = generateSequence(start) { it.plusSeconds(10) }.takeWhile { it < end }
            .filter { it !in pause && it !in gap }
            .mapIndexed { i, t -> Sample(t, 100.0 + (i % 30)) }.toList()
        WorkoutSession(
            key = SessionKey(SOURCE.id, "demo-t01"), source = SOURCE, sport = Sport.INDOOR_RUN,
            interval = TimeInterval(start, end), zone = MADRID,
            pauses = Pauses.Documented(listOf(pause)),
            totals = Totals(steps = 2900, energy = Energy(activeKcal = 160.0, totalKcal = 190.0), avgHeartRate = 114, maxHeartRate = 129),
            samples = listOf(SampleSeries(SampleType.HEART_RATE, Duration.ofSeconds(10), hr)),
            received = setOf(FragmentKind.SUMMARY, FragmentKind.SAMPLES),
            expected = setOf(FragmentKind.SUMMARY, FragmentKind.SAMPLES),
        )
    }

    /** T02 · Caminata exterior con dos pausas, tres vueltas y ruta del teléfono. */
    val t02: WorkoutSession = run {
        val start = at("2026-11-14T10:00:00"); val end = at("2026-11-14T10:45:00")
        val pauses = listOf(
            TimeInterval(at("2026-11-14T10:15:00"), at("2026-11-14T10:18:00")),
            TimeInterval(at("2026-11-14T10:30:00"), at("2026-11-14T10:31:00")),
        )
        val moving = generateSequence(start) { it.plusSeconds(30) }.takeWhile { it < end }
            .filter { t -> pauses.none { t in it } }.toList()
        val route = Route(RouteOrigin.PHONE_GPS, moving.mapIndexed { i, t ->
            val a = i * 2 * Math.PI / moving.size // circuito cerrado ficticio
            RoutePoint(t, 10.0 + 0.004 * Math.sin(a), 20.0 + 0.006 * Math.cos(a), altitudeM = 50.0, accuracyM = 5.0)
        })
        val hr = moving.mapIndexed { i, t -> Sample(t, 95.0 + (i % 15)) }
        val laps = listOf(
            Lap(1, TimeInterval(start, at("2026-11-14T10:13:00")), distanceM = 1000.0),
            Lap(2, TimeInterval(at("2026-11-14T10:13:00"), at("2026-11-14T10:29:00")), distanceM = 1000.0),
            Lap(3, TimeInterval(at("2026-11-14T10:29:00"), end), distanceM = 1200.0),
        )
        WorkoutSession(
            key = SessionKey(SOURCE.id, "demo-t02"), source = SOURCE, sport = Sport.OUTDOOR_WALK,
            interval = TimeInterval(start, end), zone = MADRID,
            pauses = Pauses.Documented(pauses),
            totals = Totals(distanceM = 3200.0, steps = 4300, energy = Energy(activeKcal = 150.0, totalKcal = 210.0), avgHeartRate = 102, maxHeartRate = 109),
            laps = laps,
            samples = listOf(SampleSeries(SampleType.HEART_RATE, Duration.ofSeconds(30), hr)),
            route = route,
            received = FragmentKind.entries.toSet(), expected = FragmentKind.entries.toSet(),
        )
    }

    val all: List<WorkoutSession> get() = listOf(t01, t02)

    /** Descompone una sesión en los fragmentos que enviaría un adaptador. */
    fun fragments(s: WorkoutSession): List<SessionFragment> = buildList {
        add(SessionFragment.Summary(s.key, s.source, s.sport, s.interval, s.zone, s.pauses, s.totals, s.laps, s.expected - FragmentKind.SUMMARY))
        s.samples.forEach { add(SessionFragment.Samples(s.key, it)) }
        s.route?.let { add(SessionFragment.RouteData(s.key, it)) }
    }
}

/** Fuente de demostración: una única página con T01 y T02. Repetirla no crea duplicados. */
class DemoWorkoutSource : WorkoutSource {
    override val source = DemoSessions.SOURCE
    override suspend fun fetch(after: String?): FetchResult =
        FetchResult.Page(DemoSessions.all.flatMap(DemoSessions::fragments), cursor = "demo-v1", hasMore = false)
}
