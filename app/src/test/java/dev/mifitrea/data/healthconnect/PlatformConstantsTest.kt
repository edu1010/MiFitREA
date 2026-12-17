package dev.mifitrea.data.healthconnect

import android.health.connect.HealthConnectException
import android.health.connect.HealthPermissions
import android.health.connect.datatypes.Device
import android.health.connect.datatypes.ExerciseSegmentType
import android.health.connect.datatypes.ExerciseSessionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrasta las constantes propias con las de android.jar (compileSdk 36). Los campos static final
 * de la plataforma se insertan al compilar, así que la prueba no necesita un dispositivo.
 */
class PlatformConstantsTest {

    @Test
    fun exerciseTypes_matchPlatformNotJetpack() {
        assertEquals(ExerciseSessionType.EXERCISE_SESSION_TYPE_OTHER_WORKOUT, HcExerciseTypes.OTHER_WORKOUT)
        assertEquals(ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING, HcExerciseTypes.BIKING)
        assertEquals(ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING_STATIONARY, HcExerciseTypes.BIKING_STATIONARY)
        assertEquals(ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING, HcExerciseTypes.RUNNING)
        assertEquals(ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING_TREADMILL, HcExerciseTypes.RUNNING_TREADMILL)
        assertEquals(ExerciseSessionType.EXERCISE_SESSION_TYPE_WALKING, HcExerciseTypes.WALKING)
    }

    @Test
    fun permissionNames_matchHealthPermissions() {
        val expected = mapOf(
            HcPermission.READ_EXERCISE to HealthPermissions.READ_EXERCISE,
            HcPermission.READ_EXERCISE_ROUTES to HealthPermissions.READ_EXERCISE_ROUTES,
            HcPermission.READ_HEART_RATE to HealthPermissions.READ_HEART_RATE,
            HcPermission.READ_DISTANCE to HealthPermissions.READ_DISTANCE,
            HcPermission.READ_STEPS to HealthPermissions.READ_STEPS,
            HcPermission.READ_SPEED to HealthPermissions.READ_SPEED,
            HcPermission.READ_ACTIVE_CALORIES_BURNED to HealthPermissions.READ_ACTIVE_CALORIES_BURNED,
            HcPermission.READ_TOTAL_CALORIES_BURNED to HealthPermissions.READ_TOTAL_CALORIES_BURNED,
        )
        assertEquals(HcPermission.entries.toSet(), expected.keys)
        expected.forEach { (p, name) -> assertEquals(name, HcPlatformPermissions.nameOf(p)) }
        // Sólo lectura: ningún permiso de escritura en el adaptador.
        assertTrue(HcPermission.entries.none { HcPlatformPermissions.nameOf(it).contains(".WRITE_") })
    }

    @Test
    fun routePermission_onlyFromApi35() {
        assertEquals(35, HcPlatformPermissions.minSdk(HcPermission.READ_EXERCISE_ROUTES))
        HcPermission.entries.filter { it != HcPermission.READ_EXERCISE_ROUTES }
            .forEach { assertEquals(34, HcPlatformPermissions.minSdk(it)) }
    }

    @Test
    fun segmentTypes_mapPauseAndRestOnly() {
        assertEquals(67, ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_PAUSE)
        assertEquals(66, ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_REST)
        assertEquals(HcSegmentKind.PAUSE, PlatformHealthRecordsGateway.segmentKind(ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_PAUSE))
        assertEquals(HcSegmentKind.REST, PlatformHealthRecordsGateway.segmentKind(ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_REST))
        assertEquals(HcSegmentKind.OTHER, PlatformHealthRecordsGateway.segmentKind(ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_UNKNOWN))
        assertEquals(HcSegmentKind.OTHER, PlatformHealthRecordsGateway.segmentKind(9999))
    }

    @Test
    fun deviceTypes_matchPlatform() {
        val expected = mapOf(
            Device.DEVICE_TYPE_WATCH to "WATCH",
            Device.DEVICE_TYPE_PHONE to "PHONE",
            Device.DEVICE_TYPE_SCALE to "SCALE",
            Device.DEVICE_TYPE_RING to "RING",
            Device.DEVICE_TYPE_HEAD_MOUNTED to "HEAD_MOUNTED",
            Device.DEVICE_TYPE_FITNESS_BAND to "FITNESS_BAND",
            Device.DEVICE_TYPE_CHEST_STRAP to "CHEST_STRAP",
            Device.DEVICE_TYPE_SMART_DISPLAY to "SMART_DISPLAY",
        )
        assertEquals(expected, PlatformHealthRecordsGateway.DEVICE_TYPES)
        assertNull(PlatformHealthRecordsGateway.DEVICE_TYPES[Device.DEVICE_TYPE_UNKNOWN])
    }

    @Test
    fun errorTranslation_securityBecomesSecurityException() {
        assertTrue(translateHealthConnectError(HealthConnectException.ERROR_SECURITY) is SecurityException)
        val io = translateHealthConnectError(HealthConnectException.ERROR_IO)
        assertTrue(io is HcReadFailedException)
        assertEquals(HealthConnectException.ERROR_IO, (io as HcReadFailedException).errorCode)
        assertEquals(-1L, NO_PAGE_TOKEN)
    }

    @Test
    fun unitHelpers_rejectNonFiniteAndNegative() {
        assertNull(PlatformHealthRecordsGateway.nonNegative(Double.NaN))
        assertNull(PlatformHealthRecordsGateway.nonNegative(Double.POSITIVE_INFINITY))
        assertNull(PlatformHealthRecordsGateway.nonNegative(-0.5))
        assertNull(PlatformHealthRecordsGateway.nonNegative(null))
        assertEquals(0.0, PlatformHealthRecordsGateway.nonNegative(0.0)!!, 0.0)
        // La plataforma expresa la energía en calorías; el dominio en kcal.
        assertEquals(120.0, PlatformHealthRecordsGateway.kcal(120_000.0)!!, 1e-9)
        assertNull(PlatformHealthRecordsGateway.nonNegative(PlatformHealthRecordsGateway.kcal(Double.NEGATIVE_INFINITY)))
    }
}
