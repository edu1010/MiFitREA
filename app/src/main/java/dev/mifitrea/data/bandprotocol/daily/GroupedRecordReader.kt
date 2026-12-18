package dev.mifitrea.data.bandprotocol.daily

/*
 * Lector compartido de registros por grupos de bytes (FourDimenDataParser de la referencia).
 * Confirmado con REA (BAND10-VALIDEZ.md):
 * - Los nibbles de validez se asignan en orden a los grupos con tipo y versión admitida, primero el nibble alto
 *   de cada byte. Un grupo sin nibble (validez más corta) está ausente.
 * - Bit 3 = el grupo ocupa su anchura; bit 2 = ranura alta, bit 1 = media, bit 0 = baja.
 * - Cada campo es (valor >>> inicio) & (2^bits − 1) sobre el entero little-endian sin signo del grupo; el inicio
 *   cuenta desde el bit menos significativo.
 * - Un grupo con versión mínima superior a la del fichero no tiene nibble ni ocupa bytes.
 * - Grupos dinámicos: solo se leen si otro campo ya leído del mismo registro tiene un valor concreto. Por eso los
 *   registros tienen longitud variable.
 */

/** Ranura del descriptor y su bit en el nibble de validez. */
enum class Slot(val mask: Int) { HIGH(0x4), MIDDLE(0x2), LOW(0x1) }

/**
 * Campo de [bits] bits que empieza en el bit [offset] (desde el menos significativo) del entero little-endian
 * del grupo. [slot] null = por posición en la lista (alta, media, baja).
 */
data class FieldSpec<K>(val key: K, val offset: Int, val bits: Int, val minVersion: Int = 0, val slot: Slot? = null) {
    init {
        require(offset >= 0 && bits in 1..32)
    }
}

/**
 * Grupo dinámico (DynamicValidDataType): su único campo se lee entero cuando [dependsOn] vale [existValue] en el
 * mismo registro. Si [usesNibble], además necesita el nibble con bits 3 y 2; si no, no consume nibble.
 */
data class DynamicPresence<K>(val dependsOn: K, val existValue: Long, val usesNibble: Boolean)

data class GroupSpec<K>(
    val widthBytes: Int,
    val fields: List<FieldSpec<K>>,
    val minVersion: Int = 0,
    val dynamic: DynamicPresence<K>? = null,
) {
    /** Ranura efectiva de cada campo. */
    val slots: List<Slot> = fields.mapIndexed { i, f -> f.slot ?: Slot.entries[i] }

    val usesNibble: Boolean get() = dynamic?.usesNibble ?: true

    init {
        require(widthBytes in 1..4)
        require(fields.size <= 3) { "un nibble solo habilita tres campos" }
        require(slots.toSet().size == slots.size) { "ranuras repetidas" }
        fields.forEach { require(it.offset + it.bits <= widthBytes * 8) { "campo fuera del grupo" } }
        if (dynamic != null) require(fields.size == 1 && fields[0].offset == 0 && fields[0].bits == widthBytes * 8) { "grupo dinámico de un campo completo" }
    }
}

/** Valores de un registro y bytes que ha consumido. */
data class GroupedRecord<K>(val values: Map<K, Long>, val length: Int)

class GroupedRecordReader<K> private constructor(
    private val groups: List<GroupSpec<K>>,
    /** Nibble de cada grupo; −1 si el grupo no consume nibble. */
    private val nibbles: IntArray,
    private val version: Int,
) {
    /**
     * Anchura mínima de un registro, como getOneRecordLen: grupos con nibble presente, incluidos los dinámicos con
     * nibble; excluye los dinámicos sin nibble.
     */
    val minRecordWidth: Int = groups.indices.sumOf { if (isPresent(it)) groups[it].widthBytes else 0 }

    /** El nibble del grupo indica que ocupa su anchura. False para grupos sin nibble. */
    fun isPresent(group: Int): Boolean = nibbles[group] >= 0 && nibbles[group] and 0x8 != 0

    /** Lee un registro desde [offset]. Null si faltan bytes para un grupo que debe leerse. */
    fun read(data: ByteArray, offset: Int): GroupedRecord<K>? {
        require(offset >= 0)
        val values = HashMap<K, Long>()
        var pos = offset
        for ((g, spec) in groups.withIndex()) {
            val dyn = spec.dynamic
            val read = if (dyn != null) {
                val nibbleOk = !dyn.usesNibble || (isPresent(g) && nibbles[g] and Slot.HIGH.mask != 0)
                nibbleOk && values[dyn.dependsOn] == dyn.existValue
            } else isPresent(g)
            if (!read) continue
            if (data.size - pos < spec.widthBytes) return null
            val raw = data.uLe(pos, spec.widthBytes)
            pos += spec.widthBytes
            if (dyn != null) {
                values[spec.fields[0].key] = raw
                continue
            }
            for ((i, field) in spec.fields.withIndex()) {
                if (nibbles[g] and spec.slots[i].mask == 0) continue
                if (version < field.minVersion) continue
                values[field.key] = (raw ushr field.offset) and ((1L shl field.bits) - 1)
            }
        }
        return GroupedRecord(values, pos - offset)
    }

    companion object {
        /** Grupos del descriptor que entran en [version]. */
        fun <K> activeGroups(layout: List<GroupSpec<K>>, version: Int) = layout.filter { version >= it.minVersion }

        /**
         * [layout] es el descriptor completo. Los nibbles que faltan en [validity] dejan sus grupos ausentes, como
         * en la referencia.
         */
        fun <K> create(layout: List<GroupSpec<K>>, validity: ByteArray, version: Int): GroupedRecordReader<K> {
            val groups = activeGroups(layout, version)
            var n = 0
            val nibbles = IntArray(groups.size) { i ->
                if (!groups[i].usesNibble) return@IntArray -1
                val index = n++
                if (index / 2 >= validity.size) return@IntArray 0
                val byte = validity[index / 2].toInt() and 0xFF
                if (index % 2 == 0) byte ushr 4 else byte and 0x0F
            }
            return GroupedRecordReader(groups, nibbles, version)
        }

        /** Número de nibbles que necesita el descriptor para [version]. */
        fun <K> nibbleCount(layout: List<GroupSpec<K>>, version: Int) = activeGroups(layout, version).count { it.usesNibble }
    }
}

/** Separa el cuerpo diario en validez y datos según [DailyHypotheses.BODY_SKIP_BYTES]. */
internal class DailyBody(val validity: ByteArray, val data: ByteArray) {
    companion object {
        fun split(body: ByteArray, validityLength: Int, skip: Int = DailyHypotheses.BODY_SKIP_BYTES): DailyBody? {
            if (body.size < skip + validityLength) return null
            return DailyBody(body.copyOfRange(skip, skip + validityLength), body.copyOfRange(skip + validityLength, body.size))
        }
    }
}

internal fun ByteArray.u32le(at: Int): Long = (0..3).fold(0L) { acc, i -> acc or ((this[at + i].toLong() and 0xFF) shl (8 * i)) }

internal fun ByteArray.uLe(at: Int, width: Int): Long = (0 until width).fold(0L) { acc, i -> acc or ((this[at + i].toLong() and 0xFF) shl (8 * i)) }
