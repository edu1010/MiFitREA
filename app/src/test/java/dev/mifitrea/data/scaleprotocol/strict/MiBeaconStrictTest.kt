package dev.mifitrea.data.scaleprotocol.strict

import dev.mifitrea.data.scaleprotocol.*

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tramas MiBeacon v5 sintéticas: clave, MAC, contadores y contenido inventados; cifradas offline con Bouncy Castle
 * 1.79 (AES-CCM, nonce MAC invertida ‖ product ID y contador ‖ contador extendido, AAD 0x11, MIC 4). No proceden de
 * ninguna báscula.
 */
internal object StrictSyntheticBeacons {
    const val MAC = "CC:DD:EE:00:00:01"
    val KEY: BindKey get() = BindKey.fromHex("0f1e2d3c 4b5a6978 8796a5b4 c3d2e1f0")!!

    /** Perfil 1, 72,5 kg, 68 lpm, 512,3 Ω, marca 1700000000. */
    const val MEASUREMENT = "4859d9302aab5d8d1aeaac621f834ae3ee12345632e4dce8"
    /** Perfil 1, impedancia 498,7 Ω (segundo paquete). */
    const val HIGH_FREQUENCY = "4859d9302b68827a05405a2cad3d96ed8f1234575ddfa158"
    /** Todo a cero: persona bajada. */
    const val STEPPED_OFF = "4859d9302c2e2d083c7ea93ad9f47c93f51234588ecf4b67"
    /** Perfil 2, 95,7 kg sin pulso ni impedancia (calcetines), marca 1700000010. */
    const val WEIGHT_ONLY = "4859d9302d9d64dbef00555cd359b4f55312345941d0fc01"

    fun frame(text: String, mac: String = MAC): MiBeaconFrame =
        (MiBeaconParser.parse(hex(text), mac) as MiBeaconParseResult.Parsed).frame

    fun decrypted(text: String): MiBeaconDecryptResult.Decrypted =
        MiBeaconDecryptor.decrypt(frame(text), KEY) as MiBeaconDecryptResult.Decrypted
}

class MiBeaconStrictTest {

    @Test fun cabecera_v5_cifrada_con_objeto() {
        val f = StrictSyntheticBeacons.frame(StrictSyntheticBeacons.MEASUREMENT)
        assertEquals(5, f.version)
        assertTrue(f.encrypted)
        assertTrue(f.objectIncluded)
        assertTrue(f.registered)
        assertFalse(f.macIncluded)
        assertFalse(f.mesh)
        assertEquals(0x30D9, f.productId)
        assertEquals(0x2A, f.frameCounter)
        assertEquals(19, f.body.size)
        assertArrayEquals(hex("ccddee000001"), f.mac)
        assertFalse(f.toString().contains("CC:DD", ignoreCase = true))
    }

    @Test fun nonce_mac_invertida_producto_contador_y_extendido() {
        val f = StrictSyntheticBeacons.frame(StrictSyntheticBeacons.MEASUREMENT)
        assertEquals("010000eeddccd9302a123456", MiBeaconDecryptor.nonce(f, hex("123456")).toHex())
    }

    @Test fun descifra_el_objeto_de_pesada() {
        val d = StrictSyntheticBeacons.decrypted(StrictSyntheticBeacons.MEASUREMENT)
        val o = d.objects.single()
        assertEquals(0x6E16, o.id)
        assertEquals("01d5920c5000f15365", o.data.toHex())
    }

    @Test fun clave_erronea_es_clave_no_valida() {
        val other = BindKey.fromHex("00".repeat(16))!!
        assertEquals(MiBeaconDecryptResult.InvalidKey, MiBeaconDecryptor.decrypt(StrictSyntheticBeacons.frame(StrictSyntheticBeacons.MEASUREMENT), other))
    }

    @Test fun corrupcion_de_cualquier_byte_protegido_da_clave_no_valida() {
        val good = hex(StrictSyntheticBeacons.MEASUREMENT)
        // 0–1 frame control cambia el formato; el resto (producto, contador, carga, extendido, MIC) entra en el nonce o el MIC.
        for (i in 2 until good.size) {
            val bad = good.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            val frame = (MiBeaconParser.parse(bad, StrictSyntheticBeacons.MAC) as MiBeaconParseResult.Parsed).frame
            assertEquals("byte $i", MiBeaconDecryptResult.InvalidKey, MiBeaconDecryptor.decrypt(frame, StrictSyntheticBeacons.KEY))
        }
        val otherMac = StrictSyntheticBeacons.frame(StrictSyntheticBeacons.MEASUREMENT, "CC:DD:EE:00:00:02")
        assertEquals(MiBeaconDecryptResult.InvalidKey, MiBeaconDecryptor.decrypt(otherMac, StrictSyntheticBeacons.KEY))
    }

    @Test fun trama_corta_mesh_o_mac_invalida_se_rechazan() {
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.TOO_SHORT), MiBeaconParser.parse(hex("48590d"), StrictSyntheticBeacons.MAC))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.MESH), MiBeaconParser.parse(hex("c859d9302a00"), StrictSyntheticBeacons.MAC))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.INVALID_MAC), MiBeaconParser.parse(hex(StrictSyntheticBeacons.MEASUREMENT), "no-mac"))
        assertEquals(MiBeaconParseResult.Rejected(MiBeaconRejection.TRUNCATED), MiBeaconParser.parse(hex("4859d9302a0102"), StrictSyntheticBeacons.MAC))
    }

    @Test fun trama_en_claro_entrega_objetos_sin_clave() {
        val f = (MiBeaconParser.parse(hex("4050d9300716 6e09 01d5920c5000f15365"), StrictSyntheticBeacons.MAC) as MiBeaconParseResult.Parsed).frame
        val r = MiBeaconDecryptor.decrypt(f, StrictSyntheticBeacons.KEY) as MiBeaconDecryptResult.NotEncrypted
        assertEquals(0x6E16, r.objects!!.single().id)
    }

    @Test fun lista_de_objetos_truncada_es_nula() {
        assertNull(MiBeaconObjects.split(hex("166e09 01d592")))
        assertNull(MiBeaconObjects.split(hex("166e")))
        assertEquals(2, MiBeaconObjects.split(hex("166e01aa 0110 00"))!!.size)
    }

    @Test fun bindkey_formato_y_ocultacion() {
        assertNull(BindKey.fromHex("0f1e"))
        assertNull(BindKey.fromHex("zz".repeat(16)))
        val k = StrictSyntheticBeacons.KEY
        assertEquals("BindKey(oculta)", k.toString())
    }
}
