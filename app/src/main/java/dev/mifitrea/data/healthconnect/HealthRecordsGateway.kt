package dev.mifitrea.data.healthconnect

import dev.mifitrea.domain.TimeInterval

/**
 * Lectura mínima de Health Connect. Las pruebas usan una implementación simulada. El adaptador de
 * plataforma (API 34+) es [PlatformHealthRecordsGateway]: traduce SecurityException a
 * [HcPermissionRevokedException] y nunca captura CancellationException.
 */
interface HealthRecordsGateway {
    suspend fun grantedPermissions(): Set<HcPermission>

    /** Sesiones de ejercicio que se solapan con [window], paginadas. */
    suspend fun readSessions(window: TimeInterval, pageToken: String?): HcPage<HcExerciseSession>

    /** Registros de [metrics] solapados con [interval] y filtrados por [origin]. */
    suspend fun readAssociated(interval: TimeInterval, origin: String, metrics: Set<HcMetric>): HcAssociatedRecords

    /**
     * Ruta de una sesión cuya lectura devolvió [HcRouteResult.ConsentRequired]. En Android implica una
     * pantalla de consentimiento por sesión; aquí se simula su resultado.
     */
    suspend fun requestRoute(sessionId: String): HcRouteResult
}

/** Se ha retirado un permiso durante la lectura. */
class HcPermissionRevokedException(val missing: Set<HcPermission>) : Exception("permiso retirado: $missing")

/**
 * Constantes de tipo de ejercicio de la API de plataforma android.health.connect
 * (ExerciseSessionType.EXERCISE_SESSION_TYPE_*), contrastadas con android.jar de las API 34 y 36.
 * Son distintas de las de la biblioteca Jetpack androidx.health.connect (p. ej. RUNNING 56 allí,
 * 33 aquí). [HcExerciseSession.exerciseType] conserva siempre el código de plataforma sin traducir.
 * PlatformConstantsTest comprueba que coinciden con el SDK.
 */
object HcExerciseTypes {
    const val OTHER_WORKOUT = 58
    const val BIKING = 4
    const val BIKING_STATIONARY = 5
    const val RUNNING = 33
    const val RUNNING_TREADMILL = 34
    const val WALKING = 53
}
