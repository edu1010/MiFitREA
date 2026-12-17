package dev.mifitrea.data.healthconnect

import java.time.Instant
import java.time.ZoneOffset

/*
 * Espejo mínimo, en Kotlin puro, de los registros de Health Connect que necesita la importación de
 * entrenamientos. No depende del SDK: el futuro adaptador Android convertirá los registros reales
 * a estos tipos (y sus constantes numéricas a los enumerados de aquí).
 *
 * Unidades: metros, kcal, pasos, ppm y m/s. Un valor ausente no existe como registro; nunca se
 * representa con 0.
 */

/** Permisos de lectura que la importación puede usar. Ninguno se pide todavía. */
enum class HcPermission {
    READ_EXERCISE,
    READ_EXERCISE_ROUTES,
    READ_HEART_RATE,
    READ_DISTANCE,
    READ_STEPS,
    READ_SPEED,
    READ_ACTIVE_CALORIES_BURNED,
    READ_TOTAL_CALORIES_BURNED,
}

/** Métricas asociadas a una sesión y el permiso que exige cada una. */
enum class HcMetric(val permission: HcPermission) {
    DISTANCE(HcPermission.READ_DISTANCE),
    STEPS(HcPermission.READ_STEPS),
    ACTIVE_ENERGY(HcPermission.READ_ACTIVE_CALORIES_BURNED),
    TOTAL_ENERGY(HcPermission.READ_TOTAL_CALORIES_BURNED),
    HEART_RATE(HcPermission.READ_HEART_RATE),
    SPEED(HcPermission.READ_SPEED),
}

/** Dispositivo tal como lo declara la app de origen. Puede faltar o ser genérico. */
data class HcDevice(val manufacturer: String?, val model: String?, val type: String?)

/**
 * Metadatos de un registro.
 * [id] es el identificador estable que asigna Health Connect; [lastModified] cambia en cada actualización.
 */
data class HcMetadata(
    val id: String,
    val dataOrigin: String,
    val lastModified: Instant,
    val clientRecordId: String? = null,
    val clientRecordVersion: Long = 0,
    val device: HcDevice? = null,
)

/** Pausa explícita frente a descanso: sólo PAUSE descuenta tiempo activo. */
enum class HcSegmentKind { PAUSE, REST, OTHER }

data class HcSegment(val start: Instant, val end: Instant, val kind: HcSegmentKind)

data class HcLap(val start: Instant, val end: Instant, val lengthM: Double? = null)

data class HcRoutePoint(
    val time: Instant,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val horizontalAccuracyM: Double? = null,
)

/** Resultado de ruta como lo expone Health Connect. */
sealed interface HcRouteResult {
    data object NoData : HcRouteResult
    data object ConsentRequired : HcRouteResult
    data class Data(val points: List<HcRoutePoint>) : HcRouteResult
}

data class HcExerciseSession(
    val metadata: HcMetadata,
    /** Constante de Health Connect sin traducir; ver [HcExerciseTypes]. */
    val exerciseType: Int,
    val start: Instant,
    val end: Instant,
    val startZoneOffset: ZoneOffset? = null,
    val endZoneOffset: ZoneOffset? = null,
    val segments: List<HcSegment> = emptyList(),
    val laps: List<HcLap> = emptyList(),
    val route: HcRouteResult = HcRouteResult.NoData,
)

/** Registro de intervalo con un único valor (distancia, pasos, energía). */
data class HcIntervalRecord(
    val metadata: HcMetadata,
    val start: Instant,
    val end: Instant,
    val value: Double,
)

data class HcSample(val time: Instant, val value: Double)

/** Registro con muestras (pulso, velocidad). */
data class HcSeriesRecord(
    val metadata: HcMetadata,
    val start: Instant,
    val end: Instant,
    val samples: List<HcSample>,
)

/** Registros asociados leídos para el intervalo de una sesión. Una métrica no leída no figura en el mapa. */
data class HcAssociatedRecords(
    val intervals: Map<HcMetric, List<HcIntervalRecord>> = emptyMap(),
    val series: Map<HcMetric, List<HcSeriesRecord>> = emptyMap(),
)

data class HcPage<T>(val items: List<T>, val nextPageToken: String?)
