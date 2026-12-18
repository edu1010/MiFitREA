package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.domain.scale.ScaleMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Valores de referencia calculados a mano (y repetidos con una hoja independiente) a partir de las fórmulas
 * descritas en ignore/investigacion/S400-P2.md. Perfiles y pesadas inventados.
 *
 * Ejemplo hombre 175 cm, 35 años, 72,5 kg, Z50 512,3 Ω:
 *   grasa = 100·(−0,3315·175 + 0,6216·72,5 + 0,0183·35 + 0,0085·512,3 + 22,554)/72,5 = 20,14 → 20,1 %
 *   masa grasa = r(20,1/100·72,5) = 14,6; magra = 57,9; BMR = 21,6·57,9 + 370 = 1620,64 → 1621
 *   puntuación de edad ≈ −1,15 → desplazamiento −1 → 35 + 1 − 4 = 32 años
 */
class BodyCompositionCalculatorTest {

    private fun values(profile: BodyProfile, w: Double, z50: Double, z250: Double) =
        BodyCompositionCalculator.compute(w, null, z50, z250, profile).mapValues { it.value.value }

    private fun assertReport(expected: Map<ScaleMetric, Double>, actual: Map<ScaleMetric, Double>) {
        expected.forEach { (metric, value) -> assertEquals(metric.name, value, actual.getValue(metric), 1e-9) }
    }

    @Test fun hombre_adulto() {
        val v = values(BodyProfile(175.0, 35, BiologicalSex.MALE), 72.5, 512.3, 498.7)
        assertEquals(23.6734693877551, v.getValue(ScaleMetric.BMI), 1e-9)
        assertReport(
            mapOf(
                ScaleMetric.FAT_PERCENT to 20.1, ScaleMetric.FAT_MASS to 14.6, ScaleMetric.LEAN_MASS to 57.9,
                ScaleMetric.WATER_MASS to 37.7, ScaleMetric.WATER_PERCENT to 52.0, ScaleMetric.PROTEIN_PERCENT to 22.9,
                ScaleMetric.PROTEIN_MASS to 16.6, ScaleMetric.BONE_MASS to 3.0, ScaleMetric.BONE_PERCENT to 4.1,
                ScaleMetric.MUSCLE_MASS to 54.9, ScaleMetric.MUSCLE_PERCENT to 75.7, ScaleMetric.SKELETAL_MUSCLE to 26.2,
                ScaleMetric.VISCERAL_FAT to 11.0, ScaleMetric.BMR to 1621.0, ScaleMetric.BODY_AGE to 32.0,
            ),
            v,
        )
    }

    @Test fun mujer_adulta() {
        val v = values(BodyProfile(162.0, 29, BiologicalSex.FEMALE), 58.4, 610.0, 560.0)
        assertReport(
            mapOf(
                ScaleMetric.FAT_PERCENT to 30.1, ScaleMetric.FAT_MASS to 17.6, ScaleMetric.LEAN_MASS to 40.8,
                ScaleMetric.WATER_MASS to 29.5, ScaleMetric.WATER_PERCENT to 50.5, ScaleMetric.PROTEIN_PERCENT to 14.6,
                ScaleMetric.PROTEIN_MASS to 8.5, ScaleMetric.BONE_MASS to 2.3, ScaleMetric.BONE_PERCENT to 3.9,
                ScaleMetric.MUSCLE_MASS to 38.5, ScaleMetric.MUSCLE_PERCENT to 65.9, ScaleMetric.SKELETAL_MUSCLE to 20.4,
                ScaleMetric.VISCERAL_FAT to 8.0, ScaleMetric.BMR to 1251.0, ScaleMetric.BODY_AGE to 27.0,
            ),
            v,
        )
    }

    @Test fun nina_usa_tablas_juveniles() {
        val v = values(BodyProfile(150.0, 12, BiologicalSex.FEMALE), 40.0, 700.0, 650.0)
        assertReport(
            mapOf(
                ScaleMetric.FAT_PERCENT to 20.1, ScaleMetric.FAT_MASS to 8.0, ScaleMetric.LEAN_MASS to 32.0,
                ScaleMetric.WATER_MASS to 20.8, ScaleMetric.PROTEIN_MASS to 9.2, ScaleMetric.BONE_MASS to 1.7,
                ScaleMetric.MUSCLE_MASS to 30.3, ScaleMetric.SKELETAL_MUSCLE to 13.7, ScaleMetric.VISCERAL_FAT to 5.0,
                ScaleMetric.BMR to 1061.0, ScaleMetric.BODY_AGE to 12.0,
            ),
            v,
        )
    }

    @Test fun hombre_con_sobrepeso() {
        val v = values(BodyProfile(181.0, 52, BiologicalSex.MALE), 95.0, 430.0, 410.0)
        assertReport(
            mapOf(
                ScaleMetric.FAT_PERCENT to 27.6, ScaleMetric.FAT_MASS to 26.2, ScaleMetric.WATER_PERCENT to 49.6,
                ScaleMetric.PROTEIN_PERCENT to 18.3, ScaleMetric.BONE_MASS to 3.6, ScaleMetric.MUSCLE_MASS to 65.2,
                ScaleMetric.SKELETAL_MUSCLE to 33.4, ScaleMetric.VISCERAL_FAT to 16.0, ScaleMetric.BMR to 1856.0,
                ScaleMetric.BODY_AGE to 50.0,
            ),
            v,
        )
    }

    @Test fun sin_impedancias_solo_peso_pulso_e_imc() {
        val r = BodyCompositionCalculator.compute(72.5, 68, null, null, BodyProfile(175.0, 35, BiologicalSex.MALE))
        assertEquals(setOf(ScaleMetric.WEIGHT, ScaleMetric.HEART_RATE, ScaleMetric.BMI), r.keys)
        // Con una sola impedancia tampoco se calcula composición.
        assertEquals(3, BodyCompositionCalculator.compute(72.5, 68, 512.3, null, BodyProfile(175.0, 35, BiologicalSex.MALE)).size)
    }

    @Test fun sin_perfil_no_hay_imc() {
        val r = BodyCompositionCalculator.compute(72.5, null, 512.3, 498.7, null)
        assertEquals(setOf(ScaleMetric.WEIGHT), r.keys)
        assertEquals(ValueProvenance.DEVICE, r.getValue(ScaleMetric.WEIGHT).provenance)
    }

    @Test fun menores_de_seis_sin_composicion() {
        val r = BodyCompositionCalculator.compute(20.0, null, 700.0, 650.0, BodyProfile(110.0, 5, BiologicalSex.MALE))
        assertEquals(setOf(ScaleMetric.WEIGHT, ScaleMetric.BMI), r.keys)
    }

    @Test fun propietarias_siempre_ausentes_y_procedencia_citada() {
        val r = BodyCompositionCalculator.compute(72.5, 68, 512.3, 498.7, BodyProfile(175.0, 35, BiologicalSex.MALE))
        BodyCompositionCalculator.PROPRIETARY.forEach { assertFalse(it.name, it in r) }
        assertEquals(ScaleMetric.entries.size - BodyCompositionCalculator.PROPRIETARY.size, r.size)
        r.values.filter { it.provenance == ValueProvenance.S400_FIRMWARE_PORT }.forEach {
            assertTrue(it.source.contains("bodymiscale"))
            assertTrue(it.version.startsWith("sha256:"))
        }
        assertEquals(ValueProvenance.STANDARD_FORMULA, r.getValue(ScaleMetric.BMI).provenance)
    }

    @Test fun redondeo_a_la_decima_alejandose_de_cero() {
        assertEquals(0.3, roundTenth(0.25), 1e-12)
        assertEquals(-0.3, roundTenth(-0.25), 1e-12)
        assertEquals(20.1, roundTenth(20.14), 1e-12)
        assertEquals(0.0, roundTenth(0.04), 1e-12)
    }
}
