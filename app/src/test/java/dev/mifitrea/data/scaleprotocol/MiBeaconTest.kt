package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.data.scaleprotocol.AesCcmTest.Companion.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tramas sintéticas cifradas con AesCcm y claves inventadas. Ningún dato procede de un aparato real. */
object SyntheticMiBeacon {
    /** Dirección administrada localmente, inventada. */
    const val MAC = "02:11:22:33:44:55"
    const val KEY_HEX = "000102030405060708090a0b0c0d0e0f"
    const val PRODUCT_ID = 0x1234

    /** Frame control como el descrito para la S400: v5, cifrado, con objeto, registrado, autenticación 2. */
    const val S400_FRAME_CONTROL = 0x5948

    fun encrypted(
        counter: Int,
        plain: ByteArray,
        keyHex: String = KEY_HEX,
        extendedCounter: ByteArray = byteArrayOf(0x01, 0x00, 0x00),
        frameControl: Int = S400_FRAME_CONTROL,
    ): ByteArray {
        val header = byteArrayOf(
            frameControl.toByte(), (frameControl ushr 8).toByte(),
            PRODUCT_ID.toByte(), (PRODUCT_ID ushr 8).toByte(), counter.toByte(),
        )
        val nonce = MiBeaconParser.parseMac(MAC)!!.reversedArray() + header.copyOfRange(2, 5) + extendedCounter
        val sealed = AesCcm.encrypt(hex(keyHex), nonce, byteArrayOf(0x11), plain, 4)
        val cipher = sealed.copyOfRange(0, plain.size)
        val mic = sealed.copyOfRange(plain.size, sealed.size)
        return header + cipher + extendedCounter + mic
    }

    fun s400Object(profile: Int, weightTenths: Int, heartRaw: Int, impedanceTenths: Int, epoch: Long): ByteArray {
        val packed = weightTenths.toLong() or (heartRaw.toLong() shl 11) or (impedanceTenths.toLong() shl 18)
        return byteArrayOf(0x16, 0x6E, 0x09, profile.toByte()) + le32(packed) + le32(epoch)
    }

    private fun le32(v: Long) = ByteArray(4) { (v ushr (8 * it)).toByte() }

    fun parse(serviceData: ByteArray): MiBeaconFrame =
        (MiBeaconParser.parse(serviceData, MAC) as MiBeaconParseResult.Parsed).frame
}

class MiBeaconTest {

    private val key = BindKey.fromHex(SyntheticMiBeacon.KEY_HEX)!!
    // Vector sintético de la investigación: perfil 1, 72,5 kg, 68 lpm, 512,3 Ω, marca 1700000000.
    private val plainFirst = hex("166e09 01d5920c5000f15365")

    @Test fun cabecera_s400_de_24_bytes() {
        val data = SyntheticMiBeacon.encrypted(7, plainFirst)
        assertEquals(24, data.size)
        val frame = SyntheticMiBeacon.parse(data)
        assertEquals(5, frame.version)
        assertTrue(frame.encrypted)
        assertTrue(frame.objectIncluded)
        assertTrue(frame.registered)
        assertFalse(frame.macIncluded)
        assertFalse(frame.mesh)
        assertEquals(2, frame.authMode)
        assertEquals(SyntheticMiBeacon.PRODUCT_ID, frame.productId)
        assertEquals(7, frame.frameCounter)
        assertEquals(19, frame.body.size)
        assertArrayEquals(MiBeaconParser.parseMac(SyntheticMiBeacon.MAC), frame.mac)
        assertFalse(frame.toString().contains("55"))
    }

    @Test fun mac_incluida_en_la_trama_prevalece() {
        val data = byteArrayOf(0x50, 0x20, 0x34, 0x12, 0x01) + byteArrayOf(0x66, 0x55, 0x44, 0x33, 0x22, 0x02) + hex("1010 02 aabb")
        val frame = SyntheticMiBeacon.parse(data.also { it[0] = 0x50 })
        assertTrue(frame.macIncluded)
        assertArrayEquals(hex("022233445566"), frame.mac)
        val objects = (MiBeaconDecryptor.decrypt(frame, key) as MiBeaconDecryptResult.NotEncrypted).objects!!
        assertEquals(0x1010, objects.single().id)
        assertArrayEquals(hex("aabb"), objects.single().data)
    }

    @Test fun rechaza_mesh_version_antigua_y_truncadas() {
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.TOO_SHORT), MiBeaconParser.parse(hex("4859"), SyntheticMiBeacon.MAC))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.MESH), MiBeaconParser.parse(hex("c8 59 3412 01 00000000000000000000"), SyntheticMiBeacon.MAC))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.VERSION_TOO_OLD), MiBeaconParser.parse(hex("48 10 3412 01 00000000000000000000"), SyntheticMiBeacon.MAC))
        // MAC anunciada pero sólo 3 bytes.
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.TRUNCATED), MiBeaconParser.parse(hex("50 20 3412 01 665544"), SyntheticMiBeacon.MAC))
        // Cifrada con objeto pero sin sitio para contador extendido y MIC.
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.TRUNCATED), MiBeaconParser.parse(hex("48 59 3412 01 0102030405"), SyntheticMiBeacon.MAC))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.UNSUPPORTED_CAPABILITY_IO), MiBeaconParser.parse(hex("20 50 3412 01 20 0000"), SyntheticMiBeacon.MAC))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.INVALID_MAC), MiBeaconParser.parse(SyntheticMiBeacon.encrypted(1, plainFirst), "no-es-mac"))
    }

    @Test fun anuncio_sin_objeto_es_reposo() {
        val frame = SyntheticMiBeacon.parse(hex("08 59 3412 09"))
        assertFalse(frame.objectIncluded)
        assertEquals(MiBeaconDecryptResult.Unsupported(MiBeaconDecryptResult.Unsupported.Reason.NO_OBJECT), MiBeaconDecryptor.decrypt(frame, key))
    }

    @Test fun descifra_y_separa_el_objeto_0x6e16() {
        val frame = SyntheticMiBeacon.parse(SyntheticMiBeacon.encrypted(7, plainFirst))
        val result = MiBeaconDecryptor.decrypt(frame, key) as MiBeaconDecryptResult.Decrypted
        val obj = result.objects.single()
        assertEquals(S400_OBJECT_ID, obj.id)
        assertArrayEquals(hex("01d5920c5000f15365"), obj.data)
    }

    @Test fun clave_equivocada_es_clave_no_valida() {
        val frame = SyntheticMiBeacon.parse(SyntheticMiBeacon.encrypted(7, plainFirst))
        val other = BindKey.fromHex("ffeeddccbbaa99887766554433221100")!!
        assertSame(MiBeaconDecryptResult.InvalidKey, MiBeaconDecryptor.decrypt(frame, other))
    }

    @Test fun mic_alterado_es_clave_no_valida() {
        val data = SyntheticMiBeacon.encrypted(7, plainFirst)
        data[data.size - 1] = (data.last().toInt() xor 0x01).toByte()
        assertSame(MiBeaconDecryptResult.InvalidKey, MiBeaconDecryptor.decrypt(SyntheticMiBeacon.parse(data), key))
    }

    @Test fun contador_distinto_cambia_el_nonce() {
        // Trama cifrada con el contador 7 y reetiquetada con el 8: el nonce ya no coincide.
        val data = SyntheticMiBeacon.encrypted(7, plainFirst)
        data[4] = 8
        assertSame(MiBeaconDecryptResult.InvalidKey, MiBeaconDecryptor.decrypt(SyntheticMiBeacon.parse(data), key))
    }

    @Test fun version_3_cifrada_no_se_intenta() {
        val data = SyntheticMiBeacon.encrypted(7, plainFirst, frameControl = 0x3948)
        assertEquals(
            MiBeaconDecryptResult.Unsupported(MiBeaconDecryptResult.Unsupported.Reason.LEGACY_ENCRYPTION),
            MiBeaconDecryptor.decrypt(SyntheticMiBeacon.parse(data), key),
        )
    }

    @Test fun objetos_truncados_no_se_separan() {
        assertNull(MiBeaconObjects.split(hex("166e09 01d592")))
        assertNull(MiBeaconObjects.split(hex("166e")))
        assertEquals(2, MiBeaconObjects.split(hex("0110 01 aa 0210 00"))!!.size)
        assertEquals(0, MiBeaconObjects.split(ByteArray(0))!!.size)
    }

    @Test fun bindkey_valida_formato_y_no_se_muestra() {
        assertNull(BindKey.fromHex("0011"))
        assertNull(BindKey.fromHex("zz0102030405060708090a0b0c0d0e0f"))
        val spaced = BindKey.fromHex("00010203 04050607 08090a0b 0c0d0e0f")!!
        assertArrayEquals(hex(SyntheticMiBeacon.KEY_HEX), spaced.copyBytes())
        assertFalse(spaced.toString().contains("0001"))
        assertEquals("BindKey(oculta)", key.toString())
    }

    @Test(expected = IllegalArgumentException::class)
    fun bindkey_de_otra_longitud_rechazada() {
        BindKey.of(ByteArray(15))
    }
}
