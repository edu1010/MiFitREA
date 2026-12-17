package dev.mifitrea.data.healthconnect

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectManager
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord
import android.health.connect.datatypes.DataOrigin
import android.health.connect.datatypes.Device
import android.health.connect.datatypes.DistanceRecord
import android.health.connect.datatypes.ExerciseRoute
import android.health.connect.datatypes.ExerciseSegmentType
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.IntervalRecord
import android.health.connect.datatypes.Record
import android.health.connect.datatypes.SpeedRecord
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.TotalCaloriesBurnedRecord
import android.os.Build
import androidx.annotation.RequiresApi
import dev.mifitrea.domain.TimeInterval
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Duration
import java.time.Instant

/** Paquete de Mi Fitness. Origen por defecto; configurable en [PlatformGatewayConfig.origins]. */
const val MI_FITNESS_PACKAGE = "com.xiaomi.wearable"

/**
 * Configuración del adaptador de plataforma.
 *
 * @property origins apps de origen aceptadas. Se pasan a la consulta (addDataOrigins), de modo que
 *   Health Connect no devuelve registros de otras apps; además se descartan al convertir.
 * @property pageSize registros por página, 1..5000 (máximo de la plataforma; por defecto 1000 allí).
 * @property associatedMargin ampliación de la ventana al leer métricas de una sesión. Permite ver
 *   registros que cruzan el inicio o el fin para que el normalizador los marque en vez de omitirlos
 *   en silencio. Un registro que empiece antes del margen no se ve (límite documentado).
 * @property readRoutePoints convertir puntos de ruta cuando la plataforma los entregue. Desactivado
 *   por defecto: sin él la sesión sólo indica que existe ruta y no se copia ninguna coordenada.
 * @property maxPages tope de páginas por consulta de métricas, contra bucles del origen.
 */
data class PlatformGatewayConfig(
    val origins: Set<String> = setOf(MI_FITNESS_PACKAGE),
    val pageSize: Int = 500,
    val associatedMargin: Duration = Duration.ofHours(1),
    val readRoutePoints: Boolean = false,
    val maxPages: Int = 1000,
) {
    init {
        require(origins.isNotEmpty() && origins.none { it.isBlank() }) { "origen vacío" }
        require(pageSize in 1..5000) { "pageSize fuera de 1..5000" }
        require(!associatedMargin.isNegative) { "margen negativo" }
        require(maxPages > 0) { "maxPages debe ser positivo" }
    }
}

/** Consulta de permisos en tiempo de ejecución. Inyectable para las pruebas. */
fun interface PermissionChecker {
    fun isGranted(permission: String): Boolean
}

/**
 * Nombres de permiso de la plataforma, contrastados con android.health.connect.HealthPermissions
 * de android.jar 34, 35 y 36 (PlatformConstantsTest). Se usan literales para no depender de campos
 * añadidos en la API 35.
 *
 * Permisos futuros mínimos para el manifiesto (no se declaran en esta entrega):
 * READ_EXERCISE obligatorio; READ_HEART_RATE, READ_DISTANCE, READ_STEPS, READ_SPEED,
 * READ_ACTIVE_CALORIES_BURNED y READ_TOTAL_CALORIES_BURNED opcionales por métrica;
 * READ_EXERCISE_ROUTES sólo si el usuario activa rutas (existe desde la API 35; en la 34 la ruta de
 * otra app sólo llega con el consentimiento por sesión). READ_HEALTH_DATA_HISTORY y
 * READ_HEALTH_DATA_IN_BACKGROUND (API 35) sólo cuando se activen historial antiguo o segundo plano.
 * Ningún permiso WRITE_*.
 */
object HcPlatformPermissions {
    const val READ_EXERCISE = "android.permission.health.READ_EXERCISE"
    const val READ_EXERCISE_ROUTES = "android.permission.health.READ_EXERCISE_ROUTES"
    const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
    const val READ_DISTANCE = "android.permission.health.READ_DISTANCE"
    const val READ_STEPS = "android.permission.health.READ_STEPS"
    const val READ_SPEED = "android.permission.health.READ_SPEED"
    const val READ_ACTIVE_CALORIES_BURNED = "android.permission.health.READ_ACTIVE_CALORIES_BURNED"
    const val READ_TOTAL_CALORIES_BURNED = "android.permission.health.READ_TOTAL_CALORIES_BURNED"

    fun nameOf(p: HcPermission): String = when (p) {
        HcPermission.READ_EXERCISE -> READ_EXERCISE
        HcPermission.READ_EXERCISE_ROUTES -> READ_EXERCISE_ROUTES
        HcPermission.READ_HEART_RATE -> READ_HEART_RATE
        HcPermission.READ_DISTANCE -> READ_DISTANCE
        HcPermission.READ_STEPS -> READ_STEPS
        HcPermission.READ_SPEED -> READ_SPEED
        HcPermission.READ_ACTIVE_CALORIES_BURNED -> READ_ACTIVE_CALORIES_BURNED
        HcPermission.READ_TOTAL_CALORIES_BURNED -> READ_TOTAL_CALORIES_BURNED
    }

    /** API en la que la plataforma define el permiso. */
    fun minSdk(p: HcPermission): Int = if (p == HcPermission.READ_EXERCISE_ROUTES) 35 else 34
}

/** Punto de entrada sin requisito de API: null por debajo de Android 14 o sin servicio. */
object HealthConnectPlatform {
    fun gatewayOrNull(context: Context, config: PlatformGatewayConfig = PlatformGatewayConfig()): HealthRecordsGateway? {
        if (Build.VERSION.SDK_INT < 34) return null
        return create(context.applicationContext, config)
    }

    @RequiresApi(34)
    private fun create(app: Context, config: PlatformGatewayConfig): HealthRecordsGateway? {
        val manager = app.getSystemService(HealthConnectManager::class.java) ?: return null
        return PlatformHealthRecordsGateway(
            client = ManagerRecordsClient(manager),
            permissions = { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
            config = config,
        )
    }
}

/**
 * Lectura de Health Connect con la API de plataforma (Android 14+), sin dependencias nuevas.
 * Sólo lee: no escribe, no borra y no pide permisos ni consentimiento de ruta.
 *
 * - Sólo consulta métricas cuyo permiso está concedido en ese momento; si falta, lanza
 *   [HcPermissionRevokedException] sin llamar a la plataforma.
 * - SecurityException durante la lectura (permiso retirado) pasa a [HcPermissionRevokedException].
 * - CancellationException no se captura nunca.
 * - Unidades: la plataforma da la energía en calorías (cal) y aquí se pasa a kcal (/1000).
 * - Valores no finitos o negativos: una muestra inválida se descarta (queda un hueco); un registro
 *   de intervalo inválido invalida la métrica entera (queda ausente, no parcial ni a cero).
 *
 * Límites conocidos: sin getChangeLogs (sólo lectura por ventana); Health Connect limita la lectura
 * a 30 días previos a la concesión sin READ_HEALTH_DATA_HISTORY; la lectura en segundo plano exige
 * READ_HEALTH_DATA_IN_BACKGROUND; no se distingue un registro inválido de uno ausente en el resultado.
 *
 * Puntos de verificación pendientes en un dispositivo real, con autorización:
 * V1 semántica de TimeInstantRangeFilter con registros de intervalo (inicio dentro o solape) y si
 *    hace falta otro margen; V2 que addDataOrigins excluye otras apps; V3 qué devuelve hasRoute() y
 *    getRoute() para sesiones de Mi Fitness en las API 34 y 35+; V4 HealthConnectException con
 *    ERROR_SECURITY frente a SecurityException síncrona al retirar un permiso; V5 unidades reales
 *    (energía en cal) comparando con la app de Health Connect; V6 límites de cuota
 *    (ERROR_RATE_LIMIT_EXCEEDED) con el tamaño de página elegido.
 */
@RequiresApi(34)
class PlatformHealthRecordsGateway internal constructor(
    private val client: PlatformRecordsClient,
    private val permissions: PermissionChecker,
    private val config: PlatformGatewayConfig = PlatformGatewayConfig(),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : HealthRecordsGateway {

    override suspend fun grantedPermissions(): Set<HcPermission> =
        HcPermission.entries.filter(::isGranted).toSet()

    override suspend fun readSessions(window: TimeInterval, pageToken: String?): HcPage<HcExerciseSession> {
        requireGranted(setOf(HcPermission.READ_EXERCISE))
        if (!window.end.isAfter(window.start)) return HcPage(emptyList(), null)
        val token = pageToken?.let { t -> t.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("token de página no válido") }
        val page = guarded(setOf(HcPermission.READ_EXERCISE)) {
            client.read(ExerciseSessionRecord::class.java, request(ExerciseSessionRecord::class.java, window.start, window.end, config.origins, token))
        }
        val next = page.nextPageToken.takeIf { it != NO_PAGE_TOKEN }
        check(next == null || next != token) { "paginación repetida" }
        val routesAllowed = config.readRoutePoints && isGranted(HcPermission.READ_EXERCISE_ROUTES)
        val items = page.records
            .filter { r -> originOf(r)?.let { it in config.origins } == true }
            .mapNotNull { toSession(it, routesAllowed) }
        return HcPage(items, next?.toString())
    }

    override suspend fun readAssociated(interval: TimeInterval, origin: String, metrics: Set<HcMetric>): HcAssociatedRecords {
        require(origin in config.origins) { "origen no configurado" }
        requireGranted(metrics.map { it.permission }.toSet())
        if (metrics.isEmpty() || !interval.end.isAfter(interval.start)) return HcAssociatedRecords()
        val from = interval.start.minus(config.associatedMargin)
        val to = interval.end.plus(config.associatedMargin)
        val intervals = mutableMapOf<HcMetric, List<HcIntervalRecord>>()
        val series = mutableMapOf<HcMetric, List<HcSeriesRecord>>()
        for (m in metrics.sortedBy { it.ordinal }) {
            when (m) {
                HcMetric.DISTANCE -> intervalsOf(readAll(DistanceRecord::class.java, m, origin, from, to), origin) { it.distance?.inMeters }
                HcMetric.STEPS -> intervalsOf(readAll(StepsRecord::class.java, m, origin, from, to), origin) { it.count.toDouble() }
                HcMetric.ACTIVE_ENERGY -> intervalsOf(readAll(ActiveCaloriesBurnedRecord::class.java, m, origin, from, to), origin) { kcal(it.energy?.inCalories) }
                HcMetric.TOTAL_ENERGY -> intervalsOf(readAll(TotalCaloriesBurnedRecord::class.java, m, origin, from, to), origin) { kcal(it.energy?.inCalories) }
                HcMetric.HEART_RATE -> {
                    series[m] = seriesOf(readAll(HeartRateRecord::class.java, m, origin, from, to), origin) { r ->
                        r.samples.orEmpty().map { HcSample(it.time, it.beatsPerMinute.toDouble()) }
                    }
                    null
                }
                HcMetric.SPEED -> {
                    series[m] = seriesOf(readAll(SpeedRecord::class.java, m, origin, from, to), origin) { r ->
                        r.samples.orEmpty().map { HcSample(it.time, it.speed?.inMetersPerSecond ?: Double.NaN) }
                    }
                    null
                }
            }?.let { intervals[m] = it }
        }
        return HcAssociatedRecords(intervals, series.filterValues { it.isNotEmpty() })
    }

    /**
     * No pide consentimiento: esa pantalla (HealthConnectManager.ACTION_REQUEST_EXERCISE_ROUTE con
     * EXTRA_SESSION_ID) necesita una Activity y una decisión del usuario, fuera de este adaptador.
     */
    override suspend fun requestRoute(sessionId: String): HcRouteResult = HcRouteResult.ConsentRequired

    // --- Permisos ---

    private fun isGranted(p: HcPermission): Boolean =
        sdkInt >= HcPlatformPermissions.minSdk(p) && permissions.isGranted(HcPlatformPermissions.nameOf(p))

    private fun requireGranted(needed: Set<HcPermission>) {
        val missing = needed.filterNot(::isGranted).toSet()
        if (missing.isNotEmpty()) throw HcPermissionRevokedException(missing)
    }

    private suspend fun <T> guarded(needed: Set<HcPermission>, block: suspend () -> T): T =
        try {
            block()
        } catch (e: SecurityException) {
            throw HcPermissionRevokedException(needed)
        }

    // --- Consultas ---

    private fun <T : Record> request(type: Class<T>, from: Instant, to: Instant, origins: Set<String>, token: Long?): ReadRecordsRequestUsingFilters<T> {
        val b = ReadRecordsRequestUsingFilters.Builder(type)
            .setTimeRangeFilter(TimeInstantRangeFilter.Builder().setStartTime(from).setEndTime(to).build())
            .setPageSize(config.pageSize)
        for (o in origins.sorted()) b.addDataOrigins(DataOrigin.Builder().setPackageName(o).build())
        // La plataforma rechaza combinar token y orden: no se fija el orden (ascendente por defecto).
        if (token != null) b.setPageToken(token)
        return b.build()
    }

    private suspend fun <T : Record> readAll(type: Class<T>, m: HcMetric, origin: String, from: Instant, to: Instant): List<T> {
        val out = mutableListOf<T>()
        val seen = mutableSetOf<Long>()
        var token: Long? = null
        var pages = 0
        do {
            currentCoroutineContext().ensureActive()
            check(++pages <= config.maxPages) { "demasiadas páginas" }
            val page = guarded(setOf(m.permission)) { client.read(type, request(type, from, to, setOf(origin), token)) }
            out += page.records
            token = page.nextPageToken.takeIf { it != NO_PAGE_TOKEN }
            check(token == null || seen.add(token)) { "paginación repetida" }
        } while (token != null)
        return out
    }

    // --- Conversión ---

    private fun originOf(r: Record): String? = r.metadata?.dataOrigin?.packageName

    private fun metadataOf(r: Record): HcMetadata? {
        val md = r.metadata ?: return null
        val id = md.id?.takeIf { it.isNotBlank() } ?: return null
        val origin = md.dataOrigin?.packageName?.takeIf { it.isNotBlank() } ?: return null
        return HcMetadata(
            id = id,
            dataOrigin = origin,
            lastModified = md.lastModifiedTime ?: Instant.EPOCH,
            clientRecordId = md.clientRecordId?.takeIf { it.isNotBlank() },
            clientRecordVersion = md.clientRecordVersion,
            device = deviceOf(md.device),
        )
    }

    private fun toSession(r: ExerciseSessionRecord, routesAllowed: Boolean): HcExerciseSession? {
        val meta = metadataOf(r) ?: return null
        val route = when {
            !r.hasRoute() -> HcRouteResult.NoData
            // Sin la opción activada no se toca getRoute(): ninguna coordenada sale de aquí.
            !routesAllowed -> HcRouteResult.ConsentRequired
            else -> r.route?.let { HcRouteResult.Data(routePoints(it)) } ?: HcRouteResult.ConsentRequired
        }
        return HcExerciseSession(
            metadata = meta,
            exerciseType = r.exerciseType,
            start = r.startTime,
            end = r.endTime,
            startZoneOffset = r.startZoneOffset,
            endZoneOffset = r.endZoneOffset,
            segments = r.segments.orEmpty().map { HcSegment(it.startTime, it.endTime, segmentKind(it.segmentType)) },
            laps = r.laps.orEmpty().map { HcLap(it.startTime, it.endTime, nonNegative(it.length?.inMeters)) },
            route = route,
        )
    }

    /**
     * Registros de intervalo del [origin] pedido. Si alguno trae un valor no finito o negativo, la
     * métrica entera se omite: sumar el resto daría un total incompleto presentado como real.
     */
    private fun <T : IntervalRecord> intervalsOf(records: List<T>, origin: String, value: (T) -> Double?): List<HcIntervalRecord>? {
        val out = mutableListOf<HcIntervalRecord>()
        for (r in records) {
            val meta = metadataOf(r) ?: return null
            if (meta.dataOrigin != origin) continue
            val v = nonNegative(value(r)) ?: return null
            out += HcIntervalRecord(meta, r.startTime, r.endTime, v)
        }
        return out
    }

    private fun <T : IntervalRecord> seriesOf(records: List<T>, origin: String, samples: (T) -> List<HcSample>): List<HcSeriesRecord> =
        records.mapNotNull { r ->
            val meta = metadataOf(r)?.takeIf { it.dataOrigin == origin } ?: return@mapNotNull null
            val valid = samples(r).filter { s -> validSample(r, s) }
            if (valid.isEmpty()) null else HcSeriesRecord(meta, r.startTime, r.endTime, valid)
        }

    private fun validSample(r: IntervalRecord, s: HcSample): Boolean = when (r) {
        is HeartRateRecord -> s.value.isFinite() && s.value in HEART_RATE_RANGE
        else -> s.value.isFinite() && s.value >= 0.0
    }

    private fun routePoints(route: ExerciseRoute): List<HcRoutePoint> =
        route.routeLocations.orEmpty().map { l ->
            HcRoutePoint(
                time = l.time,
                lat = l.latitude,
                lon = l.longitude,
                altitudeM = l.altitude?.inMeters?.takeIf { it.isFinite() },
                horizontalAccuracyM = nonNegative(l.horizontalAccuracy?.inMeters),
            )
        }

    internal companion object {
        /** Rango válido de pulso en la plataforma (HeartRateRecord). */
        val HEART_RATE_RANGE = 1.0..300.0

        fun kcal(calories: Double?): Double? = calories?.let { it / 1000.0 }

        fun nonNegative(v: Double?): Double? = v?.takeIf { it.isFinite() && it >= 0.0 }

        fun segmentKind(type: Int): HcSegmentKind = when (type) {
            ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_PAUSE -> HcSegmentKind.PAUSE
            ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_REST -> HcSegmentKind.REST
            else -> HcSegmentKind.OTHER
        }

        fun deviceOf(d: Device?): HcDevice? {
            if (d == null) return null
            val manufacturer = d.manufacturer?.takeIf { it.isNotBlank() }
            val model = d.model?.takeIf { it.isNotBlank() }
            val type = DEVICE_TYPES[d.type]
            if (manufacturer == null && model == null && type == null) return null
            return HcDevice(manufacturer, model, type)
        }

        /**
         * Device.DEVICE_TYPE_*. UNKNOWN (0) se trata como ausente. Literales para no depender de
         * constantes de API posteriores a la 34; PlatformConstantsTest las contrasta con el SDK.
         */
        val DEVICE_TYPES = mapOf(
            1 to "WATCH",
            2 to "PHONE",
            3 to "SCALE",
            4 to "RING",
            5 to "HEAD_MOUNTED",
            6 to "FITNESS_BAND",
            7 to "CHEST_STRAP",
            8 to "SMART_DISPLAY",
        )
    }
}
