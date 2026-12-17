package dev.mifitrea.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.FragmentKind
import dev.mifitrea.domain.Lap
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import dev.mifitrea.domain.WorkoutSession
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/*
 * Datos ficticios para las pruebas Room. Ninguno procede de un registro real.
 */

internal val BAND = Source("band10-ble", Provenance.DIRECT)
internal val IMPORT = Source("import-file", Provenance.IMPORTED, intermediary = "archivo-sintetico")

internal fun appContext(): Context = ApplicationProvider.getApplicationContext()

/** Fichero de base nuevo dentro del directorio privado del sandbox de Robolectric. */
internal fun newDbFile(): File =
    File(appContext().getDir("room-tests", Context.MODE_PRIVATE), "workouts-${UUID.randomUUID()}.db")

/** Borra la base y sus ficheros auxiliares (-wal, -shm, -journal). */
internal fun File.deleteDb() {
    listOf("", "-wal", "-shm", "-journal").forEach { File(path + it).delete() }
}

internal fun WorkoutSession.asSource(src: Source, id: String = key.externalId) = copy(key = SessionKey(src.id, id), source = src)

/**
 * Sesión con todo lo que puede perder precisión: instantes con nanosegundos, offset no entero, dobles sin
 * representación decimal corta, metadatos nulos mezclados, series largas que ocupan varios trozos y ruta larga.
 */
internal fun richSession(
    id: String = "rich-1",
    source: Source = BAND,
    hrPoints: Int = 20_000,
    routePoints: Int = 5_000,
    zone: ZoneId = ZoneOffset.ofHoursMinutes(5, 45),
): WorkoutSession {
    val start = Instant.parse("2026-03-29T00:59:59.123456789Z")
    val step = Duration.ofMillis(250).plusNanos(7) // nanos acumulados en cada punto
    // Cubre las series, la ruta, la cadencia (1 000 s) y las vueltas aunque se pidan pocas muestras.
    val end = start.plus(step.multipliedBy(maxOf(hrPoints, routePoints, 4_400).toLong() + 10))
    val hr = List(hrPoints) { i -> Sample(start.plus(step.multipliedBy(i.toLong())), 60.0 + (i % 97) / 3.0) }
    val cadence = List(1_000) { i -> Sample(start.plusSeconds(i.toLong()).plusNanos(1), if (i == 3) -0.0 else Math.PI * i) }
    val route = Route(RouteOrigin.PHONE_GPS, List(routePoints) { i ->
        RoutePoint(
            time = start.plus(step.multipliedBy(i.toLong())),
            lat = -33.0 + i * 1e-7 + 1.0 / 3.0,
            lon = 151.0 - i * 1e-7,
            altitudeM = if (i % 3 == 0) null else 12.345678901234 + i,
            accuracyM = if (i % 5 == 0) null else Double.MIN_VALUE * (i + 1),
        )
    })
    val pause = TimeInterval(start.plusSeconds(600).plusNanos(11), start.plusSeconds(660).plusNanos(999_999_999))
    return WorkoutSession(
        key = SessionKey(source.id, id), source = source, sport = Sport.OUTDOOR_RUN,
        interval = TimeInterval(start, end), zone = zone,
        pauses = Pauses.Documented(listOf(pause)),
        totals = Totals(
            distanceM = 12_345.678901234567, steps = 9_876_543_210L,
            energy = Energy(activeKcal = 0.1 + 0.2, totalKcal = 1e300),
            avgHeartRate = null, maxHeartRate = 191,
            activeDuration = Duration.ofSeconds(4_000, 123_456_789),
        ),
        laps = listOf(
            Lap(7, TimeInterval(start, start.plusSeconds(1_000).plusNanos(5)), distanceM = 1000.000000001, energy = Energy(totalKcal = 70.5)),
            Lap(8, TimeInterval(start.plusSeconds(1_000).plusNanos(5), end), distanceM = null, avgHeartRate = 150),
        ),
        // Orden de lista distinto del ordinal: se debe conservar tal cual.
        samples = listOf(
            SampleSeries(SampleType.CADENCE, null, cadence),
            SampleSeries(SampleType.HEART_RATE, Duration.ofMillis(250).plusNanos(7), hr),
            SampleSeries(SampleType.ALTITUDE, Duration.ofSeconds(5), emptyList()),
        ),
        route = route,
        received = setOf(FragmentKind.SUMMARY, FragmentKind.SAMPLES, FragmentKind.ROUTE),
        expected = setOf(FragmentKind.SUMMARY, FragmentKind.SAMPLES, FragmentKind.ROUTE),
    )
}

/** Sesión parcial: sólo resumen, faltan muestras y ruta anunciadas; métricas ausentes; pausas desconocidas. */
internal fun sparseSession(id: String = "sparse-1", source: Source = BAND): WorkoutSession {
    val start = Instant.parse("2026-10-25T00:30:00Z")
    return WorkoutSession(
        key = SessionKey(source.id, id), source = source, sport = Sport.FREE_TRAINING,
        interval = TimeInterval(start, start.plusSeconds(5_400)), zone = ZoneId.of("Europe/Madrid"),
        pauses = Pauses.Unknown,
        totals = Totals(),
        received = setOf(FragmentKind.SUMMARY),
        expected = setOf(FragmentKind.SUMMARY, FragmentKind.SAMPLES, FragmentKind.ROUTE),
    )
}
