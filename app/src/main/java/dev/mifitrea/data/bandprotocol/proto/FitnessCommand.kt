package dev.mifitrea.data.bandprotocol.proto

import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId

/*
 * Órdenes de sincronización de actividad dentro de `WearPacket` (BAND10-PROTOCOLO.md §2):
 * campo 1 tipo = 8 (fitness), campo 2 id = acción, campo 10 = mensaje fitness con un oneof.
 *
 * Hipótesis sin verificar: que los números del oneof (2 ids, 3 id, 5 petición de hoy) sean los números de
 * campo protobuf, y que el indicador de segundo plano sea el campo 1 del submensaje. Están en
 * [FitnessWire] para cambiarlos en un único lugar.
 */

object FitnessWire {
    const val PACKET_TYPE = 1
    const val PACKET_ID = 2
    const val PACKET_ERROR_CODE = 100
    const val TYPE_FITNESS = 8
    const val PACKET_FITNESS = 10

    /** Hipótesis sin verificar: números de campo del mensaje fitness. */
    const val FITNESS_IDS = 2
    const val FITNESS_ID = 3
    const val FITNESS_TODAY_REQUEST = 5
    const val TODAY_REQUEST_BACKGROUND = 1

    const val ID_TODAY = 1
    const val ID_HISTORY = 2
    const val ID_REQUEST_FILES = 3
    const val ID_REQUEST_FILE = 4
    const val ID_CONFIRM = 5
}

sealed interface FitnessCommand {
    val actionId: Int

    /** Ids de ficheros de hoy. [background] = sincronización automática en segundo plano. */
    data class TodayIds(val background: Boolean = false) : FitnessCommand {
        override val actionId get() = FitnessWire.ID_TODAY
    }

    data object HistoryIds : FitnessCommand {
        override val actionId get() = FitnessWire.ID_HISTORY
    }

    data class RequestFiles(val ids: List<FitnessFileId>) : FitnessCommand {
        init { require(ids.isNotEmpty()) }
        override val actionId get() = FitnessWire.ID_REQUEST_FILES
    }

    data class RequestFile(val id: FitnessFileId) : FitnessCommand {
        override val actionId get() = FitnessWire.ID_REQUEST_FILE
    }

    /**
     * Confirma un fichero recibido. Hipótesis: la pulsera podría marcarlo o BORRARLO, y Mi Fitness dejaría
     * de recibirlo. Solo se codifica con [FitnessConfirmPolicy.AFTER_LOCAL_STORE].
     */
    data class Confirm(val id: FitnessFileId) : FitnessCommand {
        override val actionId get() = FitnessWire.ID_CONFIRM
    }
}

/** Permiso explícito para confirmar ficheros. Desactivado por defecto. */
enum class FitnessConfirmPolicy {
    DISABLED,
    /** Confirmar solo después de guardar el fichero en local. Requiere decisión del usuario. */
    AFTER_LOCAL_STORE,
}

class ConfirmBlockedException : IllegalStateException("Confirm desactivado: podría borrar los datos de la pulsera")

class FitnessCommandEncoder(private val confirmPolicy: FitnessConfirmPolicy = FitnessConfirmPolicy.DISABLED) {
    /** `WearPacket` en claro, para el canal PB. Lanza [ConfirmBlockedException] si la política lo impide. */
    fun encode(command: FitnessCommand): ByteArray {
        if (command is FitnessCommand.Confirm && confirmPolicy != FitnessConfirmPolicy.AFTER_LOCAL_STORE) {
            throw ConfirmBlockedException()
        }
        return ProtoWriter()
            .varint(FitnessWire.PACKET_TYPE, FitnessWire.TYPE_FITNESS.toLong())
            .varint(FitnessWire.PACKET_ID, command.actionId.toLong())
            .also { w -> fitnessBody(command)?.let { w.bytes(FitnessWire.PACKET_FITNESS, it) } }
            .toByteArray()
    }

    private fun fitnessBody(command: FitnessCommand): ByteArray? = when (command) {
        is FitnessCommand.TodayIds -> ProtoWriter()
            .message(FitnessWire.FITNESS_TODAY_REQUEST) { varint(FitnessWire.TODAY_REQUEST_BACKGROUND, if (command.background) 1 else 0) }
            .toByteArray()
        FitnessCommand.HistoryIds -> null
        is FitnessCommand.RequestFiles ->
            ProtoWriter().bytes(FitnessWire.FITNESS_IDS, command.ids.fold(ByteArray(0)) { acc, id -> acc + id.bytes() }).toByteArray()
        is FitnessCommand.RequestFile -> ProtoWriter().bytes(FitnessWire.FITNESS_ID, command.id.bytes()).toByteArray()
        is FitnessCommand.Confirm -> ProtoWriter().bytes(FitnessWire.FITNESS_ID, command.id.bytes()).toByteArray()
    }
}

/** Respuesta a una orden fitness. */
sealed interface FitnessResponse {
    data class Ids(val actionId: Int, val ids: List<FitnessFileId>) : FitnessResponse
    data class Error(val actionId: Int, val code: Long) : FitnessResponse
    /** No es un paquete fitness, o su forma no encaja. */
    data class NotFitness(val reason: String) : FitnessResponse
}

object FitnessResponseDecoder {
    fun decode(wearPacket: ByteArray): FitnessResponse {
        val fields = try {
            ProtoReader.fields(wearPacket)
        } catch (e: ProtoFormatException) {
            return FitnessResponse.NotFitness("protobuf mal formado")
        }
        val type = ProtoReader.first(fields, FitnessWire.PACKET_TYPE)?.varint
        if (type != FitnessWire.TYPE_FITNESS.toLong()) return FitnessResponse.NotFitness("tipo $type")
        val action = ProtoReader.first(fields, FitnessWire.PACKET_ID)?.varint?.toInt() ?: return FitnessResponse.NotFitness("sin id")
        ProtoReader.first(fields, FitnessWire.PACKET_ERROR_CODE)?.let { if (it.varint != 0L) return FitnessResponse.Error(action, it.varint) }
        val body = ProtoReader.first(fields, FitnessWire.PACKET_FITNESS)?.bytes() ?: return FitnessResponse.Ids(action, emptyList())
        val inner = try {
            ProtoReader.fields(body)
        } catch (e: ProtoFormatException) {
            return FitnessResponse.NotFitness("mensaje fitness mal formado")
        }
        val raw = (ProtoReader.first(inner, FitnessWire.FITNESS_IDS) ?: ProtoReader.first(inner, FitnessWire.FITNESS_ID))?.bytes()
            ?: return FitnessResponse.Ids(action, emptyList())
        val ids = FitnessFileId.splitConcatenated(raw) ?: return FitnessResponse.NotFitness("ids no múltiplos de 7")
        return FitnessResponse.Ids(action, ids)
    }
}
