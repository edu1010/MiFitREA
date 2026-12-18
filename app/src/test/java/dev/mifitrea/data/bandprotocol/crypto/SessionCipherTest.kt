package dev.mifitrea.data.bandprotocol.crypto

import dev.mifitrea.data.bandprotocol.transport.L2Channel
import dev.mifitrea.data.bandprotocol.transport.L2OpCode
import dev.mifitrea.data.bandprotocol.transport.L2Packet
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cifrado falso de pruebas: XOR con un byte fijo. No es criptografía ni usa claves reales. */
class FakeXorCipher(private val mask: Int = 0x5C) : SessionCipher {
    var calls = 0
        private set

    override fun encrypt(plain: ByteArray): ByteArray = xor(plain)
    override fun decrypt(cipher: ByteArray): ByteArray = xor(cipher)
    private fun xor(b: ByteArray): ByteArray {
        calls++
        return ByteArray(b.size) { (b[it].toInt() xor mask).toByte() }
    }
}

class SessionCipherTest {
    private val plain = byteArrayOf(0x08, 0x08, 0x10, 0x02)

    @Test
    fun sealWithoutSessionIsPlainWrite() {
        val p = L2Crypto.seal(L2Channel.PB, plain, null)
        assertEquals(L2OpCode.WRITE, p.opCode)
        assertArrayEquals(plain, p.payload())
    }

    @Test
    fun sealAndOpenWithFakeCipher() {
        val cipher = FakeXorCipher()
        val p = L2Crypto.seal(L2Channel.PB, plain, cipher)
        assertEquals(L2OpCode.WRITE_ENC, p.opCode)
        assertArrayEquals(byteArrayOf(0x54, 0x54, 0x4C, 0x5E), p.payload())
        val opened = L2Crypto.open(p, cipher) as L2Open.Plain
        assertArrayEquals(plain, opened.payload())
        assertEquals(2, cipher.calls)
    }

    @Test
    fun encryptedWithoutSessionNeedsSession() {
        val p = L2Packet(L2Channel.FILE_FITNESS, L2OpCode.WRITE_ENC, byteArrayOf(1, 2))
        assertTrue(L2Crypto.open(p, null) is L2Open.NeedsSession)
    }

    @Test
    fun plainPacketIsNotDecrypted() {
        val cipher = FakeXorCipher()
        val p = L2Packet(L2Channel.FILE_FITNESS, L2OpCode.WRITE, byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), (L2Crypto.open(p, cipher) as L2Open.Plain).payload())
        assertEquals(0, cipher.calls)
    }
}
