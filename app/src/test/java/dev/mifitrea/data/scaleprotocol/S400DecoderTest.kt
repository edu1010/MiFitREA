package dev.mifitrea.data.scaleprotocol

import dev.mifitrea.data.scaleprotocol.AesCcmTest.Companion.hex
import dev.mifitrea.domain.scale.ScaleMetric
import dev.mifitrea.domain.scale.ScaleOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** Objeto 0x6E16, ensamblado de pesadas y lectura resultante. Datos sintéticos. */
class S400DecoderTest {

    private val key = BindKey.fromHex(SyntheticMiBeacon.KEY_HEX)!!
    private val t0: Instant = Instant.parse("2026-01-01T08:00:00Z")

    private fun obj(hexData: String) = MiBeaconObjects.split(hex(hexData))!!.single()

    @Test fun vector_primer_paquete() {
        val p = S400AdvertisementDecoder.decode(obj("166e09 01d5920c5000f15365"))!!
        assertEquals(1, p.profile)
        assertEquals(72.5, p.weightKg!!, 1e-9)
        assertEquals(68, p.heartRateBpm)
        assertEquals(512.3, p.impedanceOhm!!, 1e-9)
        assertEquals(Instant.ofEpochSecond(1_700_000_000), p.deviceTime)
        assertEquals(S400Packet.Kind.WEIGHT, p.kind)
    }

    @Test fun vector_segundo_paquete_sin_peso_ni_pulso() {
        val p = S400AdvertisementDecoder.decode(obj("166e09 010000ec4d00f15365"))!!
        assertNull(p.weightKg)
        assertNull(p.heartRateBpm)
        assertEquals(498.7, p.impedanceOhm!!, 1e-9)
        assertEquals(S400Packet.Kind.HIGH_FREQUENCY_IMPEDANCE, p.kind)
    }

    @Test fun ceros_y_centinelas_son_ausencias() {
        val off = S400AdvertisementDecoder.decode(obj("166e09 010000000000000000"))!!
        assertEquals(S400Packet(1, null, null, null, null), off)
        assertEquals(S400Packet.Kind.STEPPED_OFF, off.kind)
        // Peso 0x7FF (sin peso en la Pro) y pulso 127 fuera de rango.
        val sentinel = S400AdvertisementDecoder.decode(obj("166e09 01ffff030000000000"))!!
        assertNull(sentinel.weightKg)
        assertNull(sentinel.heartRateBpm)
    }

    @Test fun otros_objetos_o_longitudes_no_se_decodifican() {
        assertNull(S400AdvertisementDecoder.decode(obj("176e09 01d5920c5000f15365")))
        assertNull(S400AdvertisementDecoder.decode(obj("166e08 01d5920c5000f153")))
    }

    @Test fun cifrado_de_extremo_a_extremo() {
        val plain = SyntheticMiBeacon.s400Object(2, 801, 15, 4567, 1_700_000_100)
        val frame = SyntheticMiBeacon.parse(SyntheticMiBeacon.encrypted(40, plain))
        val objects = (MiBeaconDecryptor.decrypt(frame, key) as MiBeaconDecryptResult.Decrypted).objects
        val p = S400AdvertisementDecoder.decode(objects)!!
        assertEquals(S400Packet(2, 80.1, 65, 456.7, Instant.ofEpochSecond(1_700_000_100)), p)
    }

    private fun weight(profile: Int = 1, kg: Double = 72.5, bpm: Int? = 68, z: Double? = 512.3) = S400Packet(profile, kg, bpm, z, null)
    private fun high(profile: Int = 1, z: Double = 498.7) = S400Packet(profile, null, null, z, null)

    @Test fun une_los_dos_paquetes() {
        val a = S400MeasurementAssembler()
        assertEquals(listOf(S400MeasurementAssembler.Event.Waiting), a.accept(10, weight(), t0))
        val done = a.accept(11, high(), t0.plusSeconds(2)).single() as S400MeasurementAssembler.Event.Completed
        val w = done.weighing
        assertEquals(72.5, w.weightKg, 0.0)
        assertEquals(68, w.heartRateBpm)
        assertEquals(512.3, w.lowImpedanceOhm!!, 0.0)
        assertEquals(498.7, w.highImpedanceOhm!!, 0.0)
        assertEquals(t0, w.receivedAt)
        assertEquals(listOf(10, 11), w.frameCounters)
        assertEquals(S400Weighing.Completion.BOTH_IMPEDANCES, w.completion)
        assertTrue(w.hasBothImpedances)
    }

    @Test fun duplicados_por_contador_se_ignoran() {
        val a = S400MeasurementAssembler()
        a.accept(10, weight(), t0)
        assertEquals(listOf(S400MeasurementAssembler.Event.Duplicate), a.accept(10, weight(), t0.plusMillis(300)))
        assertEquals(1, a.accept(11, high(), t0.plusSeconds(1)).count { it is S400MeasurementAssembler.Event.Completed })
        assertEquals(listOf(S400MeasurementAssembler.Event.Duplicate), a.accept(11, high(), t0.plusSeconds(2)))
        assertEquals(listOf(S400MeasurementAssembler.Event.Duplicate), a.accept(10, weight(), t0.plusSeconds(3)))
    }

    @Test fun sin_impedancia_es_pesada_inmediata() {
        val a = S400MeasurementAssembler()
        val w = (a.accept(20, weight(z = null), t0).single() as S400MeasurementAssembler.Event.Completed).weighing
        assertEquals(S400Weighing.Completion.WEIGHT_ONLY, w.completion)
        assertNull(w.lowImpedanceOhm)
        assertNull(w.highImpedanceOhm)
        assertTrue(a.poll(t0.plusSeconds(60)).isEmpty())
    }

    @Test fun segundo_paquete_que_no_llega_caduca() {
        val a = S400MeasurementAssembler(secondPacketTimeout = Duration.ofSeconds(10))
        a.accept(30, weight(), t0)
        assertTrue(a.poll(t0.plusSeconds(9)).isEmpty())
        val w = (a.poll(t0.plusSeconds(10)).single() as S400MeasurementAssembler.Event.Completed).weighing
        assertEquals(S400Weighing.Completion.SECOND_PACKET_MISSING, w.completion)
        assertEquals(512.3, w.lowImpedanceOhm!!, 0.0)
        assertNull(w.highImpedanceOhm)
        // Un segundo paquete tardío ya no tiene a quién unirse.
        assertTrue(a.accept(31, high(), t0.plusSeconds(11)).single() is S400MeasurementAssembler.Event.Ignored)
    }

    @Test fun bajar_de_la_bascula_cierra_la_pendiente() {
        val a = S400MeasurementAssembler()
        a.accept(40, weight(), t0)
        val events = a.accept(41, S400Packet(1, null, null, null, null), t0.plusSeconds(1))
        val w = (events.single() as S400MeasurementAssembler.Event.Completed).weighing
        assertEquals(S400Weighing.Completion.SECOND_PACKET_MISSING, w.completion)
    }

    @Test fun segundo_paquete_de_otro_perfil_no_se_mezcla() {
        val a = S400MeasurementAssembler()
        a.accept(50, weight(profile = 1), t0)
        val events = a.accept(51, high(profile = 2), t0.plusSeconds(1))
        val w = (events.first() as S400MeasurementAssembler.Event.Completed).weighing
        assertNull(w.highImpedanceOhm)
        assertTrue(events.last() is S400MeasurementAssembler.Event.Ignored)
    }

    @Test fun lectura_con_origen_dispositivo_y_procedencia() {
        val weighing = S400Weighing(1, 72.5, 68, 512.3, 498.7, null, t0, listOf(1, 2), S400Weighing.Completion.BOTH_IMPEDANCES)
        val r = S400ReadingFactory.build(weighing, BodyProfile(175.0, 35, BiologicalSex.MALE), ZoneOffset.UTC)
        assertEquals(ScaleOrigin.DEVICE, r.reading.origin)
        assertEquals(t0, r.reading.at)
        assertEquals("s400-p1-${t0.epochSecond}", r.reading.id)
        assertEquals(ValueProvenance.DEVICE, r.provenance.getValue(ScaleMetric.WEIGHT).provenance)
        assertEquals(ValueProvenance.DEVICE, r.provenance.getValue(ScaleMetric.HEART_RATE).provenance)
        assertEquals(ValueProvenance.STANDARD_FORMULA, r.provenance.getValue(ScaleMetric.BMI).provenance)
        assertEquals(ValueProvenance.S400_FIRMWARE_PORT, r.provenance.getValue(ScaleMetric.FAT_PERCENT).provenance)
        assertFalse(ScaleMetric.WEIGHT in r.reading.calculated)
        assertTrue(ScaleMetric.BMI in r.reading.calculated)
        BodyCompositionCalculator.PROPRIETARY.forEach { assertFalse(it in r.reading.values) }
    }

    @Test fun lectura_con_calcetines_solo_peso_pulso_e_imc() {
        val weighing = S400Weighing(1, 72.5, null, null, null, null, t0, listOf(1), S400Weighing.Completion.WEIGHT_ONLY)
        val r = S400ReadingFactory.build(weighing, BodyProfile(175.0, 35, BiologicalSex.MALE), ZoneOffset.UTC)
        assertEquals(setOf(ScaleMetric.WEIGHT, ScaleMetric.BMI), r.reading.values.keys)
        assertEquals(S400Weighing.Completion.WEIGHT_ONLY, r.completion)
    }
}
