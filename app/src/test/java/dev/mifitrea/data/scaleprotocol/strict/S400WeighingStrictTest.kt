package dev.mifitrea.data.scaleprotocol.strict

import dev.mifitrea.data.scaleprotocol.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Objeto 0x6E16 y emparejado de pesadas con tramas sintéticas (ver StrictSyntheticBeacons). Ningún dato real. */
class S400WeighingStrictTest {

    private val t0 = Instant.parse("2026-12-18T07:00:00Z")
    private val product = 0x30D9

    private fun packet(data: String) = (S400ObjectReader.readData(hex(data)) as S400ReadResult.Packet).packet
    private fun obs(data: String, counter: Int, secs: Long = 0, device: String = "bascula-local-1", productId: Int = product) =
        S400Observation(device, productId, counter, t0.plusSeconds(secs), packet(data))

    private val m1 = "01d5920c5000f15365"     // perfil 1, 72,5 kg, 68 lpm, 512,3 Ω, 1700000000
    private val hf1 = "010000ec4d00f15365"    // perfil 1, 498,7 Ω
    private val w2 = "02bd0300000af15365"     // perfil 2, 95,7 kg, sin pulso ni impedancia

    // ---------- lectura del objeto ----------

    @Test fun lee_el_objeto_descifrado_de_una_trama() {
        val r = S400ObjectReader.read(StrictSyntheticBeacons.decrypted(StrictSyntheticBeacons.MEASUREMENT)) as S400ReadResult.Packet
        val p = r.packet
        assertEquals(1, p.profile)
        assertEquals(725, p.weightTenthsKg)
        assertEquals(72.5, p.weightKg!!, 0.0)
        assertEquals(68, p.heartRateBpm)
        assertEquals(5123, p.impedanceTenthsOhm)
        assertEquals(1_700_000_000L, p.deviceEpochSeconds)
        assertEquals(S400PacketKind.MEASUREMENT, p.kind)
    }

    @Test fun segundo_paquete_de_alta_frecuencia() {
        val p = (S400ObjectReader.read(StrictSyntheticBeacons.decrypted(StrictSyntheticBeacons.HIGH_FREQUENCY)) as S400ReadResult.Packet).packet
        assertEquals(S400PacketKind.HIGH_FREQUENCY_IMPEDANCE, p.kind)
        assertNull(p.weightTenthsKg)
        assertNull(p.heartRateBpm)
        assertEquals(4987, p.impedanceTenthsOhm)
    }

    @Test fun peso_solo_y_persona_bajada() {
        val p = (S400ObjectReader.read(StrictSyntheticBeacons.decrypted(StrictSyntheticBeacons.WEIGHT_ONLY)) as S400ReadResult.Packet).packet
        assertEquals(2, p.profile)
        assertEquals(957, p.weightTenthsKg)
        assertNull(p.heartRateBpm)
        assertNull(p.impedanceTenthsOhm)
        assertEquals(S400ReadResult.SteppedOff, S400ObjectReader.read(StrictSyntheticBeacons.decrypted(StrictSyntheticBeacons.STEPPED_OFF)))
        // Peso 0x7FF ("sin peso" en la Pro) sin pulso ni impedancia.
        assertEquals(S400ReadResult.SteppedOff, S400ObjectReader.readData(hex("01ff07000000000000")))
    }

    @Test fun campos_limite_del_empaquetado() {
        // peso 2046 (204,6 kg), pulso raw 126 (176 lpm), impedancia máxima 16383 (1638,3 Ω), sin marca.
        val packed = 2046L or (126L shl 11) or (16383L shl 18)
        val data = byteArrayOf(5) + ByteArray(4) { (packed ushr (8 * it)).toByte() } + ByteArray(4)
        val p = (S400ObjectReader.readData(data) as S400ReadResult.Packet).packet
        assertEquals(2046, p.weightTenthsKg)
        assertEquals(176, p.heartRateBpm)
        assertEquals(16383, p.impedanceTenthsOhm)
        assertNull(p.deviceEpochSeconds)
    }

    @Test fun objetos_mal_formados() {
        val bad = S400ReadResult.Malformed.Reason.LENGTH
        assertEquals(S400ReadResult.Malformed(bad), S400ObjectReader.readData(hex("01d5920c5000f153")))
        // Pulso sin peso y pulso raw 127.
        assertEquals(S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.INCONSISTENT), S400ObjectReader.readData(hex("010008000000000000")))
        val hr127 = 725L or (127L shl 11)
        val data = byteArrayOf(1) + ByteArray(4) { (hr127 ushr (8 * it)).toByte() } + ByteArray(4)
        assertEquals(S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.INCONSISTENT), S400ObjectReader.readData(data))

        val obj = MiBeaconObject(0x6E16, hex(m1))
        assertEquals(
            S400ReadResult.Malformed(S400ReadResult.Malformed.Reason.MULTIPLE_OBJECTS),
            S400ObjectReader.read(MiBeaconDecryptResult.Decrypted(listOf(obj, obj))),
        )
        assertEquals(S400ReadResult.NoWeightObject, S400ObjectReader.read(MiBeaconDecryptResult.Decrypted(listOf(MiBeaconObject(0x1001, hex("00"))))))
        assertEquals(S400ReadResult.NoWeightObject, S400ObjectReader.read(MiBeaconDecryptResult.Decrypted(emptyList())))
    }

    @Test fun product_ids_publicos_son_informativos() {
        assertTrue(PublicS400ProductIds.isListed(0x30D9))
        assertTrue(PublicS400ProductIds.isListed(0x78BD))
        assertTrue(!PublicS400ProductIds.isListed(0x1234))
    }

    // ---------- emparejado ----------

    private fun S400Event.weighing() = (this as S400Event.Weighing).weighing

    @Test fun descalzo_empareja_50_y_250_khz() {
        val a = S400WeighingAssembler()
        assertTrue(a.accept(obs(m1, 0x2A)).isEmpty())
        val w = a.accept(obs(hf1, 0x2B, 2)).single().weighing()
        assertEquals(S400WeighingStatus.COMPLETE, w.status)
        assertEquals(1, w.profile)
        assertEquals(725, w.weightTenthsKg)
        assertEquals(68, w.heartRateBpm)
        assertEquals(5123, w.impedance50kTenthsOhm)
        assertEquals(4987, w.impedance250kTenthsOhm)
        assertEquals(t0, w.receivedAt)
        assertEquals(1_700_000_000L, w.deviceEpochSeconds)
        assertTrue(a.flush().isEmpty())
    }

    @Test fun calcetines_dan_peso_solo_inmediato() {
        val w = S400WeighingAssembler().accept(obs(w2, 0x2D)).single().weighing()
        assertEquals(S400WeighingStatus.WEIGHT_ONLY, w.status)
        assertEquals(95.7, w.weightKg, 0.0)
        assertNull(w.impedance50kTenthsOhm)
        assertNull(w.impedance250kTenthsOhm)
    }

    @Test fun repeticiones_del_anuncio_son_duplicados() {
        val a = S400WeighingAssembler()
        a.accept(obs(m1, 0x2A))
        assertEquals(listOf(S400Event.Duplicate(0x2A)), a.accept(obs(m1, 0x2A, 1)))
        assertEquals(listOf(S400Event.Duplicate(0x30)), a.accept(obs(m1, 0x30, 2))) // mismo contenido, otro contador
        a.accept(obs(hf1, 0x2B, 3)).single().weighing()
        assertEquals(listOf(S400Event.Duplicate(0x2B)), a.accept(obs(hf1, 0x2B, 4)))
        assertEquals(listOf(S400Event.Duplicate(0x2D)), S400WeighingAssembler().let { b -> b.accept(obs(w2, 0x2D)); b.accept(obs(w2, 0x2D, 5)) })
    }

    @Test fun contador_reutilizado_con_otro_contenido_es_conflicto() {
        val a = S400WeighingAssembler()
        a.accept(obs(m1, 0x2A))
        assertEquals(
            listOf(S400Event.Conflict(S400Event.Conflict.Reason.COUNTER_REUSED, 0x2A)),
            a.accept(obs(hf1, 0x2A, 1)),
        )
        // Pasada la ventana de duplicados el contador puede repetirse (es de un byte); la pesada pendiente ya caducó.
        val later = a.accept(obs(w2, 0x2A, 120))
        assertEquals(S400WeighingStatus.PARTIAL, later[0].weighing().status)
        assertEquals(S400WeighingStatus.WEIGHT_ONLY, later[1].weighing().status)
    }

    @Test fun sin_segundo_paquete_queda_parcial() {
        val stepped = S400WeighingAssembler().let { a -> a.accept(obs(m1, 1)); a.steppedOff("bascula-local-1", product) }
        assertEquals(S400WeighingStatus.PARTIAL, stepped.single().weighing().status)
        assertEquals(5123, stepped.single().weighing().impedance50kTenthsOhm)
        assertNull(stepped.single().weighing().impedance250kTenthsOhm)

        val expired = S400WeighingAssembler().let { a -> a.accept(obs(m1, 1)); a.flush(t0.plusSeconds(31)) }
        assertEquals(S400WeighingStatus.PARTIAL, expired.single().weighing().status)
        assertTrue(S400WeighingAssembler().let { a -> a.accept(obs(m1, 1)); a.flush(t0.plusSeconds(29)) }.isEmpty())

        // Una pesada nueva cierra la anterior como parcial.
        val a = S400WeighingAssembler()
        a.accept(obs(m1, 1))
        val next = a.accept(obs("01de920c5001f15365", 2, 10))
        assertEquals(S400WeighingStatus.PARTIAL, next.single().weighing().status)
        assertEquals(725, next.single().weighing().weightTenthsKg)
        assertEquals(734, a.flush().single().weighing().weightTenthsKg)
    }

    @Test fun segundo_paquete_caducado_o_suelto_no_se_empareja() {
        val a = S400WeighingAssembler()
        a.accept(obs(m1, 1))
        val late = a.accept(obs(hf1, 2, 45))
        assertEquals(S400WeighingStatus.PARTIAL, late[0].weighing().status)
        assertEquals(S400Event.Unpaired(2), late[1])
        assertEquals(listOf(S400Event.Unpaired(9)), S400WeighingAssembler().accept(obs(hf1, 9)))
    }

    @Test fun solo_empareja_el_mismo_aparato_producto_y_perfil() {
        val a = S400WeighingAssembler()
        a.accept(obs(m1, 1))
        assertEquals(listOf(S400Event.Unpaired(2)), a.accept(obs(hf1, 2, 1, device = "bascula-local-2")))
        assertEquals(listOf(S400Event.Unpaired(3)), a.accept(obs(hf1, 3, 1, productId = 0x4B05)))
        assertEquals(
            listOf(S400Event.Conflict(S400Event.Conflict.Reason.PROFILE_MISMATCH, 4)),
            a.accept(obs("030000ec4d00f15365", 4, 2)),
        )
        // La pendiente sigue disponible para su paquete correcto.
        assertEquals(S400WeighingStatus.COMPLETE, a.accept(obs(hf1, 5, 3)).single().weighing().status)
    }

    @Test fun marcas_de_la_bascula_incompatibles_no_se_emparejan() {
        val a = S400WeighingAssembler()
        a.accept(obs(m1, 1))
        // Misma impedancia de 250 kHz pero marca 1700000100 (100 s después del primer paquete).
        val r = a.accept(obs("010000ec4d64f15365", 2, 1))
        assertEquals(S400WeighingStatus.PARTIAL, r[0].weighing().status)
        assertEquals(S400Event.Conflict(S400Event.Conflict.Reason.DEVICE_TIME_MISMATCH, 2), r[1])
    }

    @Test(expected = IllegalArgumentException::class) fun referencia_de_aparato_vacia() {
        S400Observation(" ", product, 1, t0, packet(m1))
    }
}
