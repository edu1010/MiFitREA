package dev.mifitrea.data.bandprotocol.proto

import java.io.ByteArrayOutputStream

/*
 * Codificación protobuf mínima propia (formato de cable público): varint (tipo 0), 64 bits (1),
 * longitud delimitada (2) y 32 bits (5). Sin dependencias ni esquemas copiados.
 */

object WireType {
    const val VARINT = 0
    const val FIXED64 = 1
    const val LENGTH_DELIMITED = 2
    const val FIXED32 = 5
}

class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, value: Long): ProtoWriter {
        tag(field, WireType.VARINT)
        rawVarint(value)
        return this
    }

    fun bool(field: Int, value: Boolean) = varint(field, if (value) 1 else 0)

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        tag(field, WireType.LENGTH_DELIMITED)
        rawVarint(value.size.toLong())
        out.write(value)
        return this
    }

    fun message(field: Int, build: ProtoWriter.() -> Unit): ProtoWriter = bytes(field, ProtoWriter().apply(build).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wire: Int) {
        require(field in 1..MAX_FIELD) { "número de campo inválido" }
        rawVarint(((field.toLong()) shl 3) or wire.toLong())
    }

    private fun rawVarint(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    companion object {
        const val MAX_FIELD = (1 shl 29) - 1
    }
}

/** Un campo leído. [varint] para tipos 0, 1 y 5 (valor bruto); [bytes] para tipo 2. */
class ProtoField(val number: Int, val wireType: Int, val varint: Long, private val data: ByteArray?) {
    fun bytes(): ByteArray? = data?.copyOf()
    override fun toString() = "ProtoField($number, wire=$wireType)"
}

class ProtoFormatException(message: String) : IllegalArgumentException(message)

object ProtoReader {
    /** Lee todos los campos de primer nivel. Lanza [ProtoFormatException] si los datos están mal formados. */
    fun fields(bytes: ByteArray): List<ProtoField> {
        val fields = ArrayList<ProtoField>()
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= bytes.size) throw ProtoFormatException("varint truncado")
                if (shift >= 64) throw ProtoFormatException("varint demasiado largo")
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
        fun fixed(n: Int): Long {
            if (bytes.size - pos < n) throw ProtoFormatException("campo fijo truncado")
            var v = 0L
            for (i in 0 until n) v = v or ((bytes[pos + i].toLong() and 0xFF) shl (8 * i))
            pos += n
            return v
        }
        while (pos < bytes.size) {
            val key = varint()
            val number = (key ushr 3)
            val wire = (key and 7).toInt()
            if (number < 1 || number > ProtoWriter.MAX_FIELD) throw ProtoFormatException("número de campo inválido")
            fields += when (wire) {
                WireType.VARINT -> ProtoField(number.toInt(), wire, varint(), null)
                WireType.FIXED64 -> ProtoField(number.toInt(), wire, fixed(8), null)
                WireType.FIXED32 -> ProtoField(number.toInt(), wire, fixed(4), null)
                WireType.LENGTH_DELIMITED -> {
                    val length = varint()
                    if (length < 0 || length > bytes.size - pos) throw ProtoFormatException("longitud fuera de rango")
                    val data = bytes.copyOfRange(pos, pos + length.toInt())
                    pos += length.toInt()
                    ProtoField(number.toInt(), wire, 0, data)
                }
                else -> throw ProtoFormatException("tipo de cable no admitido: $wire")
            }
        }
        return fields
    }

    fun first(fields: List<ProtoField>, number: Int): ProtoField? = fields.firstOrNull { it.number == number }
}
