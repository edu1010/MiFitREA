package dev.mifitrea.data.scaleprotocol.strict

/** Utilidades de prueba. Todos los valores de esta carpeta son públicos (NIST, RFC) o inventados. */
internal fun hex(text: String): ByteArray {
    val clean = text.filterNot { it.isWhitespace() }
    require(clean.length % 2 == 0)
    return ByteArray(clean.length / 2) { clean.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal fun seq(from: Int, count: Int) = ByteArray(count) { (from + it).toByte() }
