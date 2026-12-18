package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.domain.scale.ScaleMetric
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/*
 * Composición corporal de la S400 a partir de peso e impedancias de 50 y 250 kHz.
 *
 * Las fórmulas marcadas S400_FIRMWARE_PORT se basan en bodymiscale (dckiller51/bodymiscale,
 * custom_components/bodymiscale/metrics/xiaomi_home.py), licencia Apache-2.0. Según su autor, RX14 las obtuvo del
 * firmware de la S400 Pro y reproducen Xiaomi Home salvo el suavizado de impedancias que hace la báscula con la
 * pesada anterior del mismo perfil. Esta versión está reescrita con estructura y nombres propios; los coeficientes
 * y el orden de redondeos siguen a la fuente. Atribución y licencia en NOTICE (raíz) y assets/licenses/.
 *
 * Nada de esto está contrastado aún con una pesada del usuario. Puntuación, tipo corporal, cintura-cadera, peso
 * estándar y ajustes no tienen fórmula pública verificada: quedan ausentes, nunca a cero.
 */

enum class ValueProvenance {
    /** Medido y enviado por la báscula. */
    DEVICE,
    /** Fórmula estándar independiente del fabricante (p. ej. IMC). */
    STANDARD_FORMULA,
    /** Fórmula portada del firmware de la S400 a través de una fuente pública. */
    S400_FIRMWARE_PORT,
}

data class ComputedValue(
    val value: Double,
    val provenance: ValueProvenance,
    val source: String,
    val version: String,
)

enum class BiologicalSex { FEMALE, MALE }

/** Datos que introduce el usuario. La báscula no los envía. */
data class BodyProfile(val heightCm: Double, val ageYears: Int, val sex: BiologicalSex) {
    init {
        require(heightCm.isFinite() && heightCm in 50.0..250.0) { "altura fuera de rango" }
        require(ageYears in 1..120) { "edad fuera de rango" }
    }
}

object BodyCompositionCalculator {

    const val DEVICE_SOURCE = "S400 · anuncio MiBeacon 0x6E16"
    const val DEVICE_VERSION = "formato público sin verificar en ms104"
    const val STANDARD_SOURCE = "IMC = peso / altura²"
    const val STANDARD_VERSION = "OMS"
    const val PORT_SOURCE = "bodymiscale metrics/xiaomi_home.py (RX14, Apache-2.0)"
    /** SHA-256 de la copia consultada el 17/12/2026. */
    const val PORT_VERSION = "sha256:f3cf47a1d13c4b2bd1741ffe5a0db6368f9f1dc08b7499914bbc3bd1f629c849"

    /** Edad mínima para la que la fuente describe la edad corporal infantil. */
    const val MIN_COMPOSITION_AGE = 6

    /** Indicadores sin fórmula pública: siempre ausentes. */
    val PROPRIETARY: Set<ScaleMetric> = setOf(
        ScaleMetric.SCORE, ScaleMetric.BODY_TYPE, ScaleMetric.WAIST_HIP_RATIO, ScaleMetric.STANDARD_WEIGHT,
        ScaleMetric.WEIGHT_ADJUSTMENT, ScaleMetric.MUSCLE_ADJUSTMENT, ScaleMetric.FAT_ADJUSTMENT,
    )

    /**
     * Peso y pulso proceden del aparato. Con altura sale el IMC. El resto exige perfil completo, edad ≥ 6 y las
     * dos impedancias; si falta algo, esas métricas no aparecen en el resultado.
     */
    fun compute(weighing: S400Weighing, profile: BodyProfile?): Map<ScaleMetric, ComputedValue> =
        compute(weighing.weightKg, weighing.heartRateBpm, weighing.lowImpedanceOhm, weighing.highImpedanceOhm, profile)

    fun compute(
        weightKg: Double,
        heartRateBpm: Int?,
        lowImpedanceOhm: Double?,
        highImpedanceOhm: Double?,
        profile: BodyProfile?,
    ): Map<ScaleMetric, ComputedValue> {
        require(weightKg.isFinite() && weightKg > 0) { "peso no válido" }
        val out = LinkedHashMap<ScaleMetric, ComputedValue>()
        out[ScaleMetric.WEIGHT] = ComputedValue(weightKg, ValueProvenance.DEVICE, DEVICE_SOURCE, DEVICE_VERSION)
        heartRateBpm?.let {
            out[ScaleMetric.HEART_RATE] = ComputedValue(it.toDouble(), ValueProvenance.DEVICE, DEVICE_SOURCE, DEVICE_VERSION)
        }
        if (profile == null) return out
        val metres = profile.heightCm / 100
        out[ScaleMetric.BMI] = ComputedValue(weightKg / (metres * metres), ValueProvenance.STANDARD_FORMULA, STANDARD_SOURCE, STANDARD_VERSION)

        if (lowImpedanceOhm == null || highImpedanceOhm == null) return out
        if (profile.ageYears < MIN_COMPOSITION_AGE) return out
        if (!(lowImpedanceOhm > 0 && highImpedanceOhm > 0)) return out

        S400Formulas(profile, weightKg, lowImpedanceOhm, highImpedanceOhm).report().forEach { (metric, value) ->
            out[metric] = ComputedValue(value, ValueProvenance.S400_FIRMWARE_PORT, PORT_SOURCE, PORT_VERSION)
        }
        return out
    }
}

/** Redondeo a una décima alejándose de cero, como el firmware. */
internal fun roundTenth(x: Double): Double = if (x >= 0) floor(x * 10 + 0.5) / 10 else ceil(x * 10 - 0.5) / 10

private fun Double.limit(low: Double, high: Double) = coerceIn(low, high)

/**
 * Cálculos de una pesada. h en cm, w en kg, z50 y z250 en Ω. Las regresiones devuelven kg salvo la visceral,
 * que es un nivel.
 */
internal class S400Formulas(profile: BodyProfile, private val w: Double, private val z50: Double, private val z250: Double) {

    private val h = profile.heightCm
    private val age = profile.ageYears
    private val male = profile.sex == BiologicalSex.MALE

    /** Regresión con nueve coeficientes (× 10⁶): h, w, z50, z250, sus raíces y una constante. */
    private class Regression(vararg c: Long) {
        val k = c.map { it.toDouble() }.also { require(it.size == 9) }
    }

    private fun Regression.at(): Double =
        (k[0] * h + k[1] * w + k[2] * z50 + k[3] * z250 + k[4] * sqrt(h) + k[5] * sqrt(w) + k[6] * sqrt(z50) + k[7] * sqrt(z250) + k[8]) / 1e6

    private companion object {
        val WATER = Regression(2935892, 149065, -468183, 589094, -63286091, -778045, 23941529, -29784715, 424044966)
        val BONE = Regression(118543, 26106, -45544, 48749, -2271994, -155662, 2151182, -2248649, 12272558)
        val SOLIDS = Regression(160696, 28769, -60093, 65412, -3163648, -169504, 2860478, -3043837, 18045896)
        val SKELETAL = Regression(2475795, 118673, -457174, 556218, -53616294, -574893, 23989719, -28648257, 352065003)
        val VISCERAL = Regression(-1849883, 424124, 366784, -455322, 39648934, -359012, -20035428, 24213934, -265509571)

        // Grasa: altura, peso, edad, z50, constante.
        val FAT_MALE = doubleArrayOf(-0.3315, 0.6216, 0.0183, 0.0085, 22.554)
        val FAT_FEMALE = doubleArrayOf(-0.3332, 0.7509, 0.0196, 0.0072, 22.7193)

        // IMC medio por edad, de 6 a 18 años (el último vale para adultos).
        val MID_BMI_FEMALE = doubleArrayOf(14.95, 15.15, 15.4, 15.85, 16.35, 17.0, 17.75, 18.5, 19.25, 19.9, 20.3, 20.65, 21.0)
        val MID_BMI_MALE = doubleArrayOf(15.0, 15.2, 15.45, 15.8, 16.25, 16.75, 17.35, 18.0, 18.75, 19.5, 20.2, 20.75, 22.0)
        // % de grasa de referencia femenino de 6 a 13 años; desde 14, 23. Masculino, 15 a cualquier edad.
        val REF_FAT_GIRLS = doubleArrayOf(16.0, 16.0, 17.0, 18.0, 19.0, 20.0, 21.0, 22.0)

        // Pesos de la puntuación de edad corporal: peso, BMR, grasa, músculo.
        val AGE_WEIGHTS_ADULT = doubleArrayOf(-1.48615435, 0.129089458, 0.591458258, -0.000405611446)
        val AGE_WEIGHTS_YOUTH = doubleArrayOf(-1.0136192, 0.107155831, 0.277336024, -0.0349702346)
    }

    /** % de grasa sin redondear, limitado a 3–55. Sólo usa la impedancia de 50 kHz. */
    val fatPercentRaw: Double by lazy {
        val c = if (male) FAT_MALE else FAT_FEMALE
        (100 * (c[0] * h + c[1] * w + c[2] * age + c[3] * z50 + c[4]) / w).limit(3.0, 55.0)
    }

    val fatMass: Double by lazy { roundTenth(roundTenth(fatPercentRaw) / 100 * w) }

    /** Masa magra sin redondear: peso menos masa grasa redondeada. */
    val leanMassRaw: Double by lazy { w - fatMass }

    /** Masa ósea sin redondear; 0 si redondeada queda por debajo de 0,3 kg. */
    val boneRaw: Double by lazy {
        val v = BONE.at()
        if (roundTenth(v) < 0.3) 0.0 else v.limit(0.0, 5.0)
    }

    val muscleRaw: Double by lazy { (leanMassRaw - roundTenth(boneRaw)).limit(7.0, 141.5) }

    /** Proteína en kg ya redondeada y % sin redondear; agua en kg como resto de la masa magra. */
    private val waterProtein: Triple<Double, Double, Double> by lazy {
        val lean = roundTenth(leanMassRaw)
        val solids = roundTenth(SOLIDS.at())
        val firstWater = roundTenth(roundTenth(WATER.at()) + 3.0 * w / 100)
        val water = roundTenth(roundTenth(firstWater / w * 100).limit(20.0, 85.0) * w / 100)
        val proteinPercent = (lean - solids - water) / w * 100
        val proteinMass = roundTenth(roundTenth(proteinPercent).limit(5.0, 32.0) * w / 100)
        Triple(lean - solids - proteinMass, proteinPercent.limit(5.0, 32.0), proteinMass)
    }

    val bmrRaw: Double by lazy { (21.6 * roundTenth(leanMassRaw) + 370).limit(400.0, 3500.0) }

    val bmrShown: Int get() = (bmrRaw + 0.5).toInt()

    val skeletalRaw: Double by lazy {
        val m = roundTenth(muscleRaw)
        SKELETAL.at().limit(0.45 * m, 0.70 * m)
    }

    val visceralLevel: Int by lazy { (VISCERAL.at() + 0.5).toInt().coerceIn(1, 59) }

    val bodyAge: Int by lazy {
        val band = age.coerceIn(6, 18) - 6
        val midBmi = (if (male) MID_BMI_MALE else MID_BMI_FEMALE)[band]
        val refFat = when {
            male -> 15.0
            age < 14 -> REF_FAT_GIRLS[age.coerceAtLeast(6) - 6]
            else -> 23.0
        }
        val standardWeight = roundTenth(midBmi * h * h / 10000)
        val refLean = roundTenth((100 - refFat) * standardWeight / 100)
        val refBmr = (21.6 * refLean + 370.5).toInt()
        val refMusclePercent = roundTenth((100 - refFat) * 0.944)
        val fat = roundTenth(fatPercentRaw)
        val musclePercent = roundTenth(muscleRaw / w * 100)
        val c = if (age < 18) AGE_WEIGHTS_YOUTH else AGE_WEIGHTS_ADULT
        val score = ((w - standardWeight) * c[0] + (bmrShown - refBmr) * c[1] + (fat - refFat) * c[2] +
            (musclePercent - refMusclePercent) * c[3]) / 2.5
        if (age < 18) {
            val shift = when {
                score < -2 -> -1
                score >= 2 -> 1
                else -> 0
            }
            (age + shift).coerceIn(6, 17)
        } else {
            // Truncado hacia cero en el tramo negativo, como int() en la fuente.
            val shift = when {
                score < -10 -> -10
                score >= 2 -> 2
                score >= 0 -> score.toInt() + 1
                else -> score.toInt()
            }
            (age - shift - 4).coerceIn(18, 100)
        }
    }

    /** Valores tal como se mostrarían, en kg, %, nivel, kcal o años. */
    fun report(): Map<ScaleMetric, Double> {
        val (water, proteinPercent, proteinMass) = waterProtein
        val bone = roundTenth(boneRaw)
        return linkedMapOf(
            ScaleMetric.FAT_PERCENT to roundTenth(fatPercentRaw),
            ScaleMetric.FAT_MASS to fatMass,
            ScaleMetric.LEAN_MASS to roundTenth(leanMassRaw),
            ScaleMetric.WATER_MASS to roundTenth(water),
            ScaleMetric.WATER_PERCENT to roundTenth(roundTenth(water) / w * 100),
            ScaleMetric.PROTEIN_PERCENT to roundTenth(proteinPercent),
            ScaleMetric.PROTEIN_MASS to proteinMass,
            ScaleMetric.BONE_MASS to bone,
            ScaleMetric.BONE_PERCENT to roundTenth(bone / w * 100),
            ScaleMetric.MUSCLE_MASS to roundTenth(muscleRaw),
            ScaleMetric.MUSCLE_PERCENT to roundTenth(muscleRaw / w * 100),
            ScaleMetric.SKELETAL_MUSCLE to roundTenth(skeletalRaw),
            ScaleMetric.VISCERAL_FAT to visceralLevel.toDouble(),
            ScaleMetric.BMR to bmrShown.toDouble(),
            ScaleMetric.BODY_AGE to bodyAge.toDouble(),
        )
    }
}
