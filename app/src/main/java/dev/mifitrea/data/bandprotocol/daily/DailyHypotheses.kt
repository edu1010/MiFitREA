package dev.mifitrea.data.bandprotocol.daily

/**
 * Supuestos de los decodificadores diarios que NO se han verificado con datos reales ni en el código de
 * referencia (BAND10-PROTOCOLO.md §4 y §6). Cada uno es una constante para poder cambiarlo en un único lugar
 * cuando se contraste. Lo confirmado vive en los decodificadores, no aquí.
 */
object DailyHypotheses {
    /** Numeración de los bits dentro de un grupo, en el orden lógico del descriptor. */
    enum class BitNumbering { FROM_LSB, FROM_MSB }

    /** Hipótesis sin verificar: `(off, bits)` cuenta desde el bit menos significativo del entero LE del grupo. */
    val BIT_NUMBERING = BitNumbering.FROM_LSB

    /**
     * Hipótesis sin verificar: el campo i-ésimo del descriptor de un grupo usa el bit (2 − i) de su nibble de
     * validez (alto, medio, bajo). Confirmado solo para grupos de un campo en registros deportivos (bit 2).
     */
    const val FIRST_FIELD_VALIDITY_BIT = 2

    /**
     * Hipótesis sin verificar: un grupo con versión mínima superior a la del fichero no forma parte del
     * descriptor (no tiene nibble ni ocupa bytes). Si es false, conserva su nibble y sus campos quedan nulos.
     */
    const val VERSION_EXCLUDES_GROUPS = true

    /**
     * Hipótesis sin verificar: el cuerpo diario empieza, como el deportivo, por un byte que la referencia
     * salta y los bytes de validez (`FitnessDataHeader`).
     */
    const val BODY_SKIP_BYTES = 1

    /** Hipótesis sin verificar: un nibble de validez por grupo, redondeando hacia arriba a bytes enteros. */
    fun activityValidityLength(groupCount: Int): Int = (groupCount + 1) / 2

    /** Hipótesis sin verificar: el sueño nocturno y las medidas manuales no llevan bytes de validez. */
    const val NIGHT_SLEEP_VALIDITY_LENGTH = 0
    const val MANUAL_MEASURE_VALIDITY_LENGTH = 0

    /** Hipótesis sin verificar: marcas temporales en segundos Unix UTC. */
    const val TIMESTAMP_IS_UNIX_UTC = true

    /** Hipótesis sin verificar: valores de pulso que significan «sin medida». */
    val ABSENT_HEART_RATE = setOf(0, 0xFF)

    /** Hipótesis sin verificar: SpO₂ válido en porcentaje. Fuera del intervalo = ausencia. */
    val VALID_SPO2 = 1..100

    /** Hipótesis sin verificar: estrés válido de 0 a 100. Fuera del intervalo (p. ej. 0xFF) = ausencia. */
    val VALID_STRESS = 0..100

    /**
     * Hipótesis sin verificar: tipos de medida manual 1–3. Los tipos 4 (temperatura) y 5 (tensión) están
     * confirmados en [ManualMeasureKind].
     */
    val MANUAL_TYPE_GUESSES: Map<Int, ManualMeasureKind> = mapOf(
        1 to ManualMeasureKind.HEART_RATE_GUESS,
        2 to ManualMeasureKind.SPO2_GUESS,
        3 to ManualMeasureKind.STRESS_GUESS,
    )

    /**
     * Códigos de estado de sueño: sin verificar. Vacío a propósito para no inventar fases; el adaptador
     * omite los tramos con código desconocido y lo indica.
     */
    val SLEEP_STATE_CODES: Map<Int, dev.mifitrea.ui.health.SleepStage> = emptyMap()

    /** Hipótesis sin verificar: duraciones del informe de sueño en minutos. */
    const val SLEEP_DURATIONS_IN_MINUTES = true
}
