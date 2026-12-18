package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.domain.scale.ScaleMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Catálogo de campos de referencia y decodificador sin trama verificada. Sin datos reales. */
class ReferenceScaleFieldsTest {

    private val fields = ReferenceScaleFields.fields

    @Test fun inventario_de_66_campos_sin_repetidos() {
        assertEquals(66, fields.size)
        assertEquals(fields.size, fields.map { it.name }.toSet().size)
        assertEquals(12, fields.count { it.name.startsWith("measuringImpedance") && it.type == DeclaredType.INT })
    }

    @Test fun cada_metrica_tiene_como_mucho_un_candidato() {
        val byMetric = fields.mapNotNull { it.candidate }.groupingBy { it }.eachCount()
        assertTrue(byMetric.values.all { it == 1 })
    }

    @Test fun solo_los_nombres_completos_son_explicitos() {
        val explicit = fields.filter { it.confidence == MappingConfidence.EXPLICIT_NAME }.map { it.name }.toSet()
        assertEquals(setOf("weight", "heartRate", "bmi", "bmr"), explicit)
        assertEquals(ScaleMetric.WEIGHT, ReferenceScaleFields.byName("weight")!!.candidate)
        assertEquals(MappingConfidence.ABBREVIATION_HYPOTHESIS, ReferenceScaleFields.byName("bfp")!!.confidence)
    }

    @Test fun campos_personales_sin_correspondencia() {
        assertEquals(setOf("userId", "virtualId", "sn"), ReferenceScaleFields.personal)
        ReferenceScaleFields.personal.forEach { name ->
            val field = ReferenceScaleFields.byName(name)!!
            assertNull(field.candidate)
            assertEquals(DeclaredType.STRING, field.type)
        }
    }

    @Test fun metricas_sin_candidato_quedan_declaradas() {
        assertEquals(
            setOf(ScaleMetric.PROTEIN_PERCENT, ScaleMetric.MUSCLE_PERCENT, ScaleMetric.BONE_PERCENT, ScaleMetric.LEAN_MASS),
            ReferenceScaleFields.withoutCandidate,
        )
        assertEquals(25, ScaleMetric.entries.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun correspondencia_sin_confianza_no_se_admite() {
        ReferenceField("x", DeclaredType.FLOAT, ScaleMetric.WEIGHT, null)
    }

    @Test fun decodificador_no_interpreta_bytes_sin_trama_verificada() {
        // Bytes arbitrarios de prueba, no capturados de ningún aparato.
        val r = ScaleFrameDecoder.decode(S400_MODEL, byteArrayOf(0x01, 0x02, 0x03))
        val candidate = ScaleFrameDecoder.S400_MIBEACON_CANDIDATE
        assertEquals(ScaleFrameResult.NotVerified("yunmai.scales.ms104", candidate), r)
        assertEquals(ScaleFrameResult.NotVerified(S400_MODEL, candidate), ScaleFrameDecoder.decode(S400_MODEL, ByteArray(0)))
        assertEquals(PublicFormatStatus.PUBLIC_FORMAT_UNVERIFIED_ON_DEVICE, candidate.status)
        assertEquals(ScaleFrameResult.NotVerified("yunmai.scales.ms3001"), ScaleFrameDecoder.decode("yunmai.scales.ms3001", ByteArray(0)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun modelo_vacio_se_rechaza() {
        ScaleFrameDecoder.decode(" ", ByteArray(0))
    }
}
