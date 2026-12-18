package dev.mifitrea.data.scaleprotocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Vectores de ejemplo C.1–C.3 de NIST SP 800-38C (etiquetas de 4, 6 y 8 bytes). */
class AesCcmTest {

    private val key = hex("404142434445464748494a4b4c4d4e4f")

    private fun seq(from: Int, count: Int) = ByteArray(count) { (from + it).toByte() }

    @Test fun nist_c1_etiqueta_de_4_bytes() {
        val nonce = seq(0x10, 7)
        val aad = seq(0x00, 8)
        val plain = seq(0x20, 4)
        val sealed = AesCcm.encrypt(key, nonce, aad, plain, 4)
        assertArrayEquals(hex("7162015b4dac255d"), sealed)
        assertArrayEquals(plain, AesCcm.decrypt(key, nonce, aad, sealed, 4))
    }

    @Test fun nist_c2_etiqueta_de_6_bytes() {
        val nonce = seq(0x10, 8)
        val aad = seq(0x00, 16)
        val plain = seq(0x20, 16)
        val sealed = AesCcm.encrypt(key, nonce, aad, plain, 6)
        assertArrayEquals(hex("d2a1f0e051ea5f62081a7792073d593d1fc64fbfaccd"), sealed)
        assertArrayEquals(plain, AesCcm.decrypt(key, nonce, aad, sealed, 6))
    }

    @Test fun nist_c3_nonce_de_12_bytes_como_mibeacon() {
        val nonce = seq(0x10, 12)
        val aad = seq(0x00, 20)
        val plain = seq(0x20, 24)
        val sealed = AesCcm.encrypt(key, nonce, aad, plain, 8)
        assertArrayEquals(hex("e3b201a9f5b71a7a9b1ceaeccd97e70b6176aad9a4428aa5484392fbc1b09951"), sealed)
        assertArrayEquals(plain, AesCcm.decrypt(key, nonce, aad, sealed, 8))
    }

    @Test fun etiqueta_alterada_no_devuelve_texto() {
        val sealed = hex("7162015b4dac255d")
        sealed[sealed.size - 1] = (sealed.last().toInt() xor 1).toByte()
        assertNull(AesCcm.decrypt(key, seq(0x10, 7), seq(0x00, 8), sealed, 4))
    }

    @Test fun texto_alterado_no_devuelve_texto() {
        val sealed = hex("7162015b4dac255d")
        sealed[0] = (sealed[0].toInt() xor 0x80).toByte()
        assertNull(AesCcm.decrypt(key, seq(0x10, 7), seq(0x00, 8), sealed, 4))
    }

    @Test fun mas_corto_que_la_etiqueta_no_devuelve_texto() {
        assertNull(AesCcm.decrypt(key, seq(0x10, 7), ByteArray(0), ByteArray(3), 4))
    }

    @Test(expected = IllegalArgumentException::class)
    fun etiqueta_impar_rechazada() {
        AesCcm.encrypt(key, seq(0x10, 7), ByteArray(0), ByteArray(1), 5)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonce_demasiado_corto_rechazado() {
        AesCcm.encrypt(key, seq(0x10, 6), ByteArray(0), ByteArray(1), 4)
    }

    companion object {
        fun hex(s: String): ByteArray {
            val clean = s.filterNot { it.isWhitespace() }
            return ByteArray(clean.length / 2) { clean.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        }
    }
}
