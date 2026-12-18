package dev.mifitrea.data.bandprotocol.fitness

import dev.mifitrea.data.sportrecord.AssembledFitnessData
import dev.mifitrea.data.sportrecord.FitnessAssemblyError
import dev.mifitrea.data.sportrecord.FitnessAssemblyStep
import dev.mifitrea.data.sportrecord.FitnessDataAssembler
import dev.mifitrea.data.sportrecord.OutdoorSportBlock

/**
 * Ensambla las cargas L2 del canal 5 (ya descifradas) en ficheros. Delega en [FitnessDataAssembler]
 * (segmentos `u16 total · u16 seq`, CRC-32 IEEE en little-endian al final, confirmado en
 * BAND10-ENCUADRE.md) y solo añade el identificador tipado de cualquier familia.
 */
class FitnessSegmentAssembler(maxTotalBytes: Int = FitnessDataAssembler.DEFAULT_MAX_TOTAL_BYTES) {
    private val inner = FitnessDataAssembler(crc32Verify = true, maxTotalBytes = maxTotalBytes)

    fun accept(segment: ByteArray): FitnessSegmentStep = when (val step = inner.accept(segment)) {
        is FitnessAssemblyStep.Pending -> FitnessSegmentStep.Pending(step.received, step.total, step.discardedPartial)
        is FitnessAssemblyStep.Rejected -> FitnessSegmentStep.Rejected(step.error)
        is FitnessAssemblyStep.Complete -> {
            // El ensamblador ya garantiza 7 bytes de identificador.
            val id = FitnessFileId.decode(step.data.deviceId())!!
            FitnessSegmentStep.Complete(FitnessFile(id, step.data))
        }
    }

    fun reset() = inner.reset()
}

sealed interface FitnessSegmentStep {
    data class Pending(val received: Int, val total: Int, val discardedPartial: Boolean) : FitnessSegmentStep
    class Complete(val file: FitnessFile) : FitnessSegmentStep
    data class Rejected(val error: FitnessAssemblyError) : FitnessSegmentStep
}

/** Fichero verificado por CRC. El cuerpo es lo que sigue a los 7 bytes del identificador. */
class FitnessFile internal constructor(val id: FitnessFileId, private val assembled: AssembledFitnessData) {
    fun body(): ByteArray = assembled.body()

    /** Conecta con los lectores de sportrecord. Null si no es un registro exterior admitido. */
    fun outdoorSportBlock(): OutdoorSportBlock? = assembled.outdoorSportBlock()

    override fun toString() = "FitnessFile(${id.key})"
}
