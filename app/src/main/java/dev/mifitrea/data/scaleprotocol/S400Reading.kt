package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.ZoneId

/** Lectura propia de una pesada de la S400 y la procedencia de cada valor. */
data class S400Reading(
    val reading: ScaleReading,
    val provenance: Map<ScaleMetric, ComputedValue>,
    val completion: S400Weighing.Completion,
)

object S400ReadingFactory {

    /**
     * Identificador estable para no duplicar la misma pesada si se recibe dos veces: perfil y hora de recepción
     * al segundo. No contiene MAC, clave ni número de serie.
     */
    fun idOf(weighing: S400Weighing): String = "s400-p${weighing.profile}-${weighing.receivedAt.epochSecond}"

    fun build(weighing: S400Weighing, profile: BodyProfile?, zone: ZoneId): S400Reading {
        val values = BodyCompositionCalculator.compute(weighing, profile)
        val reading = ScaleReading(
            id = idOf(weighing),
            at = weighing.receivedAt,
            zone = zone,
            origin = ScaleOrigin.DEVICE,
            values = values.mapValues { it.value.value },
            calculated = values.filterValues { it.provenance != ValueProvenance.DEVICE }.keys,
        )
        return S400Reading(reading, values, weighing.completion)
    }
}
