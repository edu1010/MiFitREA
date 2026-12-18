package dev.mifitrea.data.scaleprotocol.strict

import dev.mifitrea.data.scaleprotocol.*

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Vectores publicados: NIST SP 800-38C, apéndice C (ejemplos 1–3) y RFC 3610, vector 1. Se comprobaron además
 * offline con la implementación CCM de Bouncy Castle 1.79 (sin red), independiente de este código.
 */
class AesCcmStrictTest {

    private val nistKey = seq(0x40, 16)

    private class Vector(val key: ByteArray, val nonce: ByteArray, val aad: ByteArray, val plain: ByteArray, val tag: Int, val sealed: String)

    private val vectors = listOf(
        Vector(nistKey, seq(0x10, 7), seq(0, 8), seq(0x20, 4), 4, "7162015b4dac255d"),
        Vector(nistKey, seq(0x10, 8), seq(0, 16), seq(0x20, 16), 6, "d2a1f0e051ea5f62081a7792073d593d1fc64fbfaccd"),
        Vector(nistKey, seq(0x10, 12), seq(0, 20), seq(0x20, 24), 8, "e3b201a9f5b71a7a9b1ceaeccd97e70b6176aad9a4428aa5484392fbc1b09951"),
        Vector(seq(0xC0, 16), hex("00000003020100a0a1a2a3a4a5"), seq(0, 8), seq(8, 23), 8,
            "588c979a61c663d2f066d0c2c0f989806d5f6b61dac38417e8d12cfdf926e0"),
    )

    @Test fun cifra_como_los_vectores_publicados() {
        vectors.forEach { v -> assertEquals(v.sealed, AesCcm.encrypt(v.key, v.nonce, v.aad, v.plain, v.tag).toHex()) }
    }

    @Test fun descifra_los_vectores_publicados() {
        vectors.forEach { v -> assertArrayEquals(v.plain, AesCcm.decrypt(v.key, v.nonce, v.aad, hex(v.sealed), v.tag)) }
    }

    @Test fun cualquier_bit_alterado_invalida_la_etiqueta() {
        val v = vectors[2] // nonce de 12 bytes, como MiBeacon
        val sealed = hex(v.sealed)
        for (i in sealed.indices) for (bit in 0 until 8) {
            val bad = sealed.copyOf().also { it[i] = (it[i].toInt() xor (1 shl bit)).toByte() }
            assertNull("byte $i bit $bit", AesCcm.decrypt(v.key, v.nonce, v.aad, bad, v.tag))
        }
        val badAad = v.aad.copyOf().also { it[0] = 1 }
        assertNull(AesCcm.decrypt(v.key, v.nonce, badAad, sealed, v.tag))
        val badNonce = v.nonce.copyOf().also { it[11] = 0 }
        assertNull(AesCcm.decrypt(v.key, badNonce, v.aad, sealed, v.tag))
        val badKey = v.key.copyOf().also { it[15] = 0 }
        assertNull(AesCcm.decrypt(badKey, v.nonce, v.aad, sealed, v.tag))
    }

    @Test fun truncado_o_alargado_se_rechaza() {
        val v = vectors[0]
        val sealed = hex(v.sealed)
        assertNull(AesCcm.decrypt(v.key, v.nonce, v.aad, sealed.copyOf(sealed.size - 1), v.tag))
        assertNull(AesCcm.decrypt(v.key, v.nonce, v.aad, sealed + byteArrayOf(0), v.tag))
        assertNull(AesCcm.decrypt(v.key, v.nonce, v.aad, ByteArray(2), v.tag))
    }

    @Test fun ida_y_vuelta_sin_datos_ni_aad() {
        val sealed = AesCcm.encrypt(nistKey, seq(0x10, 12), ByteArray(0), ByteArray(0), 4)
        assertEquals(4, sealed.size)
        assertArrayEquals(ByteArray(0), AesCcm.decrypt(nistKey, seq(0x10, 12), ByteArray(0), sealed, 4))
    }

    @Test(expected = IllegalArgumentException::class) fun nonce_demasiado_corto() {
        AesCcm.encrypt(nistKey, ByteArray(6), ByteArray(0), ByteArray(1), 4)
    }

    @Test(expected = IllegalArgumentException::class) fun etiqueta_impar() {
        AesCcm.encrypt(nistKey, ByteArray(12), ByteArray(0), ByteArray(1), 5)
    }

    @Test(expected = IllegalArgumentException::class) fun clave_de_longitud_invalida() {
        AesCcm.encrypt(ByteArray(15), ByteArray(12), ByteArray(0), ByteArray(1), 4)
    }
}
