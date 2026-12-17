package dev.mifitrea.data.healthconnect

import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.datatypes.Record
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Página devuelta por la plataforma. [nextPageToken] vale [NO_PAGE_TOKEN] cuando no hay más.
 * Existe porque ReadRecordsResponse no tiene constructor público y no se puede fabricar en pruebas.
 */
class PlatformPage<T>(val records: List<T>, val nextPageToken: Long)

/** Valor de la plataforma para «sin más páginas» y para «primera página». Verificado en android-all 14. */
const val NO_PAGE_TOKEN = -1L

/**
 * Única operación de la plataforma que usa el adaptador: lectura por filtros. No hay escrituras,
 * borrados, agregados ni lecturas por identificador.
 */
@RequiresApi(34)
internal interface PlatformRecordsClient {
    suspend fun <T : Record> read(type: Class<T>, request: ReadRecordsRequestUsingFilters<T>): PlatformPage<T>
}

/** Error de lectura distinto de seguridad. El mensaje sólo contiene el código, nunca datos de salud. */
class HcReadFailedException(val errorCode: Int) : Exception("lectura de Health Connect fallida, código $errorCode")

/**
 * Traduce el código de HealthConnectException. ERROR_SECURITY pasa a SecurityException para que el
 * adaptador lo trate como permiso retirado. Pura y probada sin plataforma.
 */
@RequiresApi(34)
internal fun translateHealthConnectError(errorCode: Int): Exception =
    if (errorCode == HealthConnectException.ERROR_SECURITY) SecurityException("Health Connect: permiso denegado")
    else HcReadFailedException(errorCode)

/**
 * Cliente real sobre HealthConnectManager. No se ejecuta en las pruebas: no hay acceso real en esta
 * fase. Cancelación: la plataforma no permite anular la llamada en curso; si la corrutina se
 * cancela, CancellationException se propaga de inmediato y el resultado tardío se descarta
 * (resume sobre una continuación cancelada no tiene efecto).
 */
@RequiresApi(34)
internal class ManagerRecordsClient(private val manager: HealthConnectManager) : PlatformRecordsClient {

    override suspend fun <T : Record> read(type: Class<T>, request: ReadRecordsRequestUsingFilters<T>): PlatformPage<T> =
        suspendCancellableCoroutine { cont ->
            manager.readRecords(
                request,
                DIRECT,
                object : OutcomeReceiver<ReadRecordsResponse<T>, HealthConnectException> {
                    override fun onResult(result: ReadRecordsResponse<T>) {
                        cont.resume(PlatformPage(result.records.orEmpty(), result.nextPageToken))
                    }

                    override fun onError(error: HealthConnectException) {
                        cont.resumeWithException(translateHealthConnectError(error.errorCode))
                    }
                },
            )
        }

    private companion object {
        /** El resultado sólo se entrega a la continuación; no hace trabajo en el hilo de Binder. */
        val DIRECT = Executor { it.run() }
    }
}
