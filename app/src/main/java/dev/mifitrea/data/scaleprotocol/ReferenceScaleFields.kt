package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.domain.scale.ScaleMetric

/*
 * Lo que se sabe hoy de la pesada de la S400 (modelo yunmai.scales.ms104), separado de lo que falta.
 *
 * No hay ninguna trama Bluetooth verificada. Este paquete no decodifica bytes: sólo cataloga los campos del
 * modelo de resultado de la app de referencia, tal como aparecen en sus metadatos, y declara qué ScaleMetric
 * podría corresponder a cada uno y con qué grado de confianza. Ese modelo es posterior a la comunicación con
 * el aparato, no se ha asociado a ms104 y no indica qué campos manda la báscula y cuáles se calculan.
 */

/** Modelo confirmado en la unidad del usuario. No equivale a ms103 ni a ms3001. */
const val S400_MODEL = "yunmai.scales.ms104"

/** Grado de apoyo para relacionar un campo de referencia con una métrica propia. */
enum class MappingConfidence {
    /** El nombre del campo es una palabra completa con un solo significado razonable (weight, heartRate…). */
    EXPLICIT_NAME,
    /** Abreviatura (bfp, bwm…): hipótesis a confirmar con una pesada de referencia. Nunca usar sin contrastar. */
    ABBREVIATION_HYPOTHESIS,
}

/** Tipo JVM declarado en DEX. La anchura de la trama, el orden de bytes y la escala siguen sin conocerse. */
enum class DeclaredType { FLOAT, INT, LONG, SHORT, BYTE, STRING }

/**
 * Campo del modelo de resultado de pesada de la referencia (clase WeightResult del módulo de báscula de la app de
 * referencia, base 3.60.0i). [candidate] null = sin correspondencia propuesta.
 */
data class ReferenceField(
    val name: String,
    val type: DeclaredType,
    val candidate: ScaleMetric? = null,
    val confidence: MappingConfidence? = null,
) {
    init {
        require(name.isNotBlank())
        require((candidate == null) == (confidence == null)) { "una correspondencia necesita su grado de confianza" }
    }
}

object ReferenceScaleFields {

    private fun f(name: String, type: DeclaredType) = ReferenceField(name, type)
    private fun explicit(name: String, type: DeclaredType, m: ScaleMetric) = ReferenceField(name, type, m, MappingConfidence.EXPLICIT_NAME)
    private fun guess(name: String, type: DeclaredType, m: ScaleMetric) = ReferenceField(name, type, m, MappingConfidence.ABBREVIATION_HYPOTHESIS)

    private val F = DeclaredType.FLOAT
    private val I = DeclaredType.INT
    private val S = DeclaredType.SHORT
    private val B = DeclaredType.BYTE

    /**
     * Los 66 campos de instancia observados (se excluye Companion), en el orden alfabético que devuelve el inventario.
     * Identificadores de usuario y número de serie quedan fuera de toda correspondencia: no se importarán.
     */
    val fields: List<ReferenceField> = listOf(
        guess("bfm", F, ScaleMetric.FAT_MASS),
        guess("bfp", F, ScaleMetric.FAT_PERCENT),
        guess("bmc", F, ScaleMetric.BONE_MASS),
        explicit("bmi", F, ScaleMetric.BMI),
        explicit("bmr", F, ScaleMetric.BMR),
        guess("bs", S, ScaleMetric.SCORE),
        guess("bt", S, ScaleMetric.BODY_TYPE),
        guess("bwm", F, ScaleMetric.WATER_MASS),
        guess("bwp", F, ScaleMetric.WATER_PERCENT),
        f("cin", I),
        f("eofa", B), f("eofb", B), f("eofl", B), f("eoma", B), f("eomb", B), f("eoml", B),
        guess("fControl", F, ScaleMetric.FAT_ADJUSTMENT),
        explicit("heartRate", I, ScaleMetric.HEART_RATE),
        f("lafm", F), f("lafms", S), f("lam", F), f("lams", S),
        f("limBmi", F),
        f("llfm", F), f("llfms", S), f("llm", F), f("llms", S),
        guess("mControl", F, ScaleMetric.MUSCLE_ADJUSTMENT),
        guess("ma", B, ScaleMetric.BODY_AGE),
    ) + (1..12).map { f("measuringImpedance$it", I) } + listOf(
        guess("pm", F, ScaleMetric.PROTEIN_MASS),
        f("rafm", F), f("rafms", S), f("ram", F), f("rams", S),
        f("rlfm", F), f("rlfms", S), f("rlm", F), f("rlms", S),
        f("sbc", B),
        guess("sbw", F, ScaleMetric.STANDARD_WEIGHT),
        guess("slm", F, ScaleMetric.SKELETAL_MUSCLE),
        f("sn", DeclaredType.STRING),
        f("tfm", F), f("tfms", S),
        f("time", DeclaredType.LONG),
        guess("tm", F, ScaleMetric.MUSCLE_MASS),
        f("tms", S),
        f("userId", DeclaredType.STRING),
        f("version", I),
        guess("vfr", S, ScaleMetric.VISCERAL_FAT),
        f("virtualId", DeclaredType.STRING),
        guess("wControl", F, ScaleMetric.WEIGHT_ADJUSTMENT),
        explicit("weight", F, ScaleMetric.WEIGHT),
        guess("whr", F, ScaleMetric.WAIST_HIP_RATIO),
    )

    /** Campos que identifican a personas o aparatos. Nunca se copian ni se muestran. */
    val personal: Set<String> = setOf("userId", "virtualId", "sn")

    /** Métricas propias sin ningún campo candidato en la referencia: deben mostrarse como ausentes o calcularse aparte. */
    val withoutCandidate: Set<ScaleMetric>
        get() = ScaleMetric.entries.toSet() - fields.mapNotNull { it.candidate }.toSet()

    fun byName(name: String): ReferenceField? = fields.firstOrNull { it.name == name }
}

/** Resultado de intentar interpretar una carga útil de báscula. */
sealed interface ScaleFrameResult {
    /** No existe disposición verificada para este modelo: no se interpreta ningún byte. */
    data class NotVerified(val model: String) : ScaleFrameResult
}

/**
 * Punto de entrada para la futura decodificación de la pesada. Mientras no haya una trama de ms104 capturada y
 * contrastada con su pesada, siempre responde NotVerified y no inspecciona el contenido.
 */
object ScaleFrameDecoder {
    fun decode(model: String, payload: ByteArray): ScaleFrameResult {
        require(model.isNotBlank()) { "modelo vacío" }
        return ScaleFrameResult.NotVerified(model)
    }
}
