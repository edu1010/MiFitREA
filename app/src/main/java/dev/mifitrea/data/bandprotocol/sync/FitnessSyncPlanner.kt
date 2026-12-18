package dev.mifitrea.data.bandprotocol.sync

import dev.mifitrea.data.bandprotocol.fitness.FitnessFile
import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId
import dev.mifitrea.data.bandprotocol.proto.FitnessCommand
import dev.mifitrea.data.bandprotocol.proto.FitnessConfirmPolicy
import dev.mifitrea.data.bandprotocol.proto.FitnessResponse
import dev.mifitrea.data.bandprotocol.proto.FitnessWire

/*
 * Máquina de estados pura de una sincronización de ficheros de actividad. No envía nada: devuelve las
 * acciones que la capa de E/S debe ejecutar y recibe los eventos de vuelta. Pide los ids de hoy y,
 * opcionalmente, los históricos; descarta los ya guardados; pide los ficheros de uno en uno y espera a que
 * cada uno se guarde en local. Nunca emite Confirm salvo con [FitnessConfirmPolicy.AFTER_LOCAL_STORE].
 */

data class FitnessSyncOptions(
    val includeHistory: Boolean = true,
    val background: Boolean = false,
    val confirmPolicy: FitnessConfirmPolicy = FitnessConfirmPolicy.DISABLED,
    /** Intentos por fichero, incluido el primero. */
    val maxAttemptsPerFile: Int = 2,
) {
    init {
        require(maxAttemptsPerFile >= 1)
    }
}

enum class FitnessSyncPhase { IDLE, AWAITING_TODAY_IDS, AWAITING_HISTORY_IDS, AWAITING_FILE, AWAITING_STORE, DONE, ABORTED }

enum class FitnessSyncAbort { ID_REQUEST_FAILED, ID_REQUEST_TIMEOUT }

data class FitnessSyncReport(
    val stored: List<FitnessFileId>,
    val alreadyKnown: List<FitnessFileId>,
    val failed: List<FitnessFileId>,
    val confirmed: List<FitnessFileId>,
)

sealed interface FitnessSyncAction {
    data class Send(val command: FitnessCommand) : FitnessSyncAction
    /** Guardar en local y avisar con [FitnessSyncPlanner.onStored]. */
    class Store(val file: FitnessFile) : FitnessSyncAction
    data class Finished(val report: FitnessSyncReport) : FitnessSyncAction
    data class Aborted(val reason: FitnessSyncAbort, val report: FitnessSyncReport) : FitnessSyncAction
}

class FitnessSyncPlanner(private val options: FitnessSyncOptions = FitnessSyncOptions()) {
    var phase: FitnessSyncPhase = FitnessSyncPhase.IDLE
        private set

    /** Eventos recibidos fuera de lugar (fase incorrecta o fichero no pedido). Se ignoran. */
    var ignoredEvents: Int = 0
        private set

    private var known: Set<String> = emptySet()
    private val discovered = LinkedHashMap<String, FitnessFileId>()
    private val queue = ArrayDeque<FitnessFileId>()
    private var current: FitnessFileId? = null
    private var attempts = 0
    private val stored = ArrayList<FitnessFileId>()
    private val alreadyKnown = ArrayList<FitnessFileId>()
    private val failed = ArrayList<FitnessFileId>()
    private val confirmed = ArrayList<FitnessFileId>()

    /** [knownKeys] son las [FitnessFileId.key] ya guardadas en local. */
    fun start(knownKeys: Set<String> = emptySet()): List<FitnessSyncAction> {
        if (phase != FitnessSyncPhase.IDLE) return ignored()
        known = knownKeys.toSet()
        phase = FitnessSyncPhase.AWAITING_TODAY_IDS
        return listOf(FitnessSyncAction.Send(FitnessCommand.TodayIds(options.background)))
    }

    fun onResponse(response: FitnessResponse): List<FitnessSyncAction> {
        val expectedAction = when (phase) {
            FitnessSyncPhase.AWAITING_TODAY_IDS -> FitnessWire.ID_TODAY
            FitnessSyncPhase.AWAITING_HISTORY_IDS -> FitnessWire.ID_HISTORY
            else -> return ignored()
        }
        return when (response) {
            is FitnessResponse.NotFitness -> ignored()
            is FitnessResponse.Error ->
                if (response.actionId == expectedAction) abort(FitnessSyncAbort.ID_REQUEST_FAILED) else ignored()
            is FitnessResponse.Ids -> {
                if (response.actionId != expectedAction) return ignored()
                response.ids.forEach { discovered.putIfAbsent(it.key, it) }
                if (phase == FitnessSyncPhase.AWAITING_TODAY_IDS && options.includeHistory) {
                    phase = FitnessSyncPhase.AWAITING_HISTORY_IDS
                    listOf(FitnessSyncAction.Send(FitnessCommand.HistoryIds))
                } else {
                    for (id in discovered.values) if (id.key in known) alreadyKnown += id else queue += id
                    next()
                }
            }
        }
    }

    /** No llegó respuesta a tiempo. En la fase de ids aborta; con un fichero pendiente, reintenta o lo salta. */
    fun onTimeout(): List<FitnessSyncAction> = when (phase) {
        FitnessSyncPhase.AWAITING_TODAY_IDS, FitnessSyncPhase.AWAITING_HISTORY_IDS -> abort(FitnessSyncAbort.ID_REQUEST_TIMEOUT)
        FitnessSyncPhase.AWAITING_FILE -> onFileFailed()
        else -> ignored()
    }

    /** Fichero ensamblado y verificado por CRC. */
    fun onFile(file: FitnessFile): List<FitnessSyncAction> {
        if (phase != FitnessSyncPhase.AWAITING_FILE || file.id != current) return ignored()
        phase = FitnessSyncPhase.AWAITING_STORE
        return listOf(FitnessSyncAction.Store(file))
    }

    /** El fichero pedido llegó corrupto o incompleto. */
    fun onFileFailed(): List<FitnessSyncAction> {
        if (phase != FitnessSyncPhase.AWAITING_FILE) return ignored()
        val id = current!!
        return if (attempts < options.maxAttemptsPerFile) {
            attempts++
            listOf(FitnessSyncAction.Send(FitnessCommand.RequestFile(id)))
        } else {
            failed += id
            next()
        }
    }

    /** La capa de datos guardó [id] de forma duradera. */
    fun onStored(id: FitnessFileId): List<FitnessSyncAction> {
        if (phase != FitnessSyncPhase.AWAITING_STORE || id != current) return ignored()
        stored += id
        val actions = ArrayList<FitnessSyncAction>()
        if (options.confirmPolicy == FitnessConfirmPolicy.AFTER_LOCAL_STORE) {
            actions += FitnessSyncAction.Send(FitnessCommand.Confirm(id))
            confirmed += id
        }
        actions += next()
        return actions
    }

    private fun next(): List<FitnessSyncAction> {
        val id = queue.removeFirstOrNull()
        if (id == null) {
            current = null
            phase = FitnessSyncPhase.DONE
            return listOf(FitnessSyncAction.Finished(report()))
        }
        current = id
        attempts = 1
        phase = FitnessSyncPhase.AWAITING_FILE
        return listOf(FitnessSyncAction.Send(FitnessCommand.RequestFile(id)))
    }

    private fun abort(reason: FitnessSyncAbort): List<FitnessSyncAction> {
        phase = FitnessSyncPhase.ABORTED
        current = null
        return listOf(FitnessSyncAction.Aborted(reason, report()))
    }

    private fun ignored(): List<FitnessSyncAction> {
        ignoredEvents++
        return emptyList()
    }

    private fun report() = FitnessSyncReport(stored.toList(), alreadyKnown.toList(), failed.toList(), confirmed.toList())
}
