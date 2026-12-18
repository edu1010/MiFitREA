package dev.mifitrea.data.scaleprotocol

import android.annotation.SuppressLint
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * AES-CCM (NIST SP 800-38C) escrito sobre el bloque AES en bruto: CBC-MAC para la etiqueta y CTR para el cifrado.
 *
 * Existe porque los anuncios MiBeacon v4/v5 usan etiquetas de 4 bytes, que el proveedor AES/GCM de Android no
 * cubre y que "AES/CCM/NoPadding" no está garantizado en todas las versiones. ECB aquí sólo cifra bloques sueltos
 * (contadores y el encadenado del MAC); nunca se aplica a datos del usuario.
 */
object AesCcm {

    private const val BLOCK = 16

    /** Devuelve texto cifrado seguido de la etiqueta de [tagLength] bytes. */
    fun encrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray, tagLength: Int): ByteArray {
        val lengthBytes = check(key, nonce, tagLength, plaintext.size)
        val aes = blockCipher(key)
        val tag = mac(aes, nonce, aad, plaintext, tagLength, lengthBytes)
        val out = ctr(aes, nonce, lengthBytes, plaintext)
        val s0 = aes.doFinal(counterBlock(nonce, lengthBytes, 0))
        return out + ByteArray(tagLength) { (tag[it].toInt() xor s0[it].toInt()).toByte() }
    }

    /** Texto plano, o null si la etiqueta no coincide (clave errónea o datos alterados). */
    fun decrypt(key: ByteArray, nonce: ByteArray, aad: ByteArray, ciphertextAndTag: ByteArray, tagLength: Int): ByteArray? {
        if (ciphertextAndTag.size < tagLength) return null
        val textLength = ciphertextAndTag.size - tagLength
        val lengthBytes = check(key, nonce, tagLength, textLength)
        val aes = blockCipher(key)
        val plaintext = ctr(aes, nonce, lengthBytes, ciphertextAndTag.copyOfRange(0, textLength))
        val s0 = aes.doFinal(counterBlock(nonce, lengthBytes, 0))
        val expected = mac(aes, nonce, aad, plaintext, tagLength, lengthBytes)
        val received = ByteArray(tagLength) { (ciphertextAndTag[textLength + it].toInt() xor s0[it].toInt()).toByte() }
        return if (MessageDigest.isEqual(expected, received)) plaintext else {
            plaintext.fill(0)
            null
        }
    }

    /** Valida parámetros y devuelve L, el número de bytes del campo de longitud (15 − longitud del nonce). */
    private fun check(key: ByteArray, nonce: ByteArray, tagLength: Int, textLength: Int): Int {
        require(key.size == 16 || key.size == 24 || key.size == 32) { "clave AES de longitud no válida" }
        require(nonce.size in 7..13) { "nonce CCM de 7 a 13 bytes" }
        require(tagLength in 4..16 && tagLength % 2 == 0) { "etiqueta CCM de 4 a 16 bytes pares" }
        val lengthBytes = 15 - nonce.size
        if (lengthBytes < 4) require(textLength.toLong() < (1L shl (8 * lengthBytes))) { "texto demasiado largo para el nonce" }
        return lengthBytes
    }

    @SuppressLint("GetInstance") // Bloque AES aislado para construir CCM; no cifra datos en modo ECB.
    private fun blockCipher(key: ByteArray): Cipher =
        Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }

    private fun mac(aes: Cipher, nonce: ByteArray, aad: ByteArray, text: ByteArray, tagLength: Int, lengthBytes: Int): ByteArray {
        val b0 = ByteArray(BLOCK)
        b0[0] = ((if (aad.isNotEmpty()) 0x40 else 0) or (((tagLength - 2) / 2) shl 3) or (lengthBytes - 1)).toByte()
        nonce.copyInto(b0, 1)
        writeBigEndian(text.size.toLong(), b0, 1 + nonce.size, lengthBytes)

        val data = ArrayList<ByteArray>()
        data += b0
        if (aad.isNotEmpty()) data += pad(encodedAadLength(aad.size) + aad)
        if (text.isNotEmpty()) data += pad(text)

        var y = ByteArray(BLOCK)
        data.forEach { chunk ->
            for (offset in chunk.indices step BLOCK) {
                val x = ByteArray(BLOCK) { (y[it].toInt() xor chunk[offset + it].toInt()).toByte() }
                y = aes.doFinal(x)
            }
        }
        return y.copyOf(tagLength)
    }

    private fun encodedAadLength(size: Int): ByteArray =
        if (size < 0xFF00) {
            byteArrayOf((size ushr 8).toByte(), size.toByte())
        } else {
            byteArrayOf(0xFF.toByte(), 0xFE.toByte(), (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte())
        }

    private fun ctr(aes: Cipher, nonce: ByteArray, lengthBytes: Int, input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var counter = 1L
        for (offset in input.indices step BLOCK) {
            val stream = aes.doFinal(counterBlock(nonce, lengthBytes, counter++))
            for (i in offset until minOf(offset + BLOCK, input.size)) {
                out[i] = (input[i].toInt() xor stream[i - offset].toInt()).toByte()
            }
        }
        return out
    }

    private fun counterBlock(nonce: ByteArray, lengthBytes: Int, counter: Long): ByteArray {
        val block = ByteArray(BLOCK)
        block[0] = (lengthBytes - 1).toByte()
        nonce.copyInto(block, 1)
        writeBigEndian(counter, block, 1 + nonce.size, lengthBytes)
        return block
    }

    private fun writeBigEndian(value: Long, target: ByteArray, offset: Int, width: Int) {
        for (i in 0 until width) {
            val shift = 8 * (width - 1 - i)
            target[offset + i] = if (shift >= 64) 0 else (value ushr shift).toByte()
        }
    }

    private fun pad(bytes: ByteArray): ByteArray {
        val rest = bytes.size % BLOCK
        return if (rest == 0) bytes else bytes.copyOf(bytes.size + BLOCK - rest)
    }
}
