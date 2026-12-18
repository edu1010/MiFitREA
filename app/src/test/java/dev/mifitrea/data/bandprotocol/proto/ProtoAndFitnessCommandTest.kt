package dev.mifitrea.data.bandprotocol.proto

import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mensajes protobuf sintéticos escritos a mano. */
class ProtoAndFitnessCommandTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private val idA = bytes(0x10, 0x20, 0x30, 0x40, 0x04, 0x02, 0x0C)
    private val idB = bytes(0x11, 0x21, 0x31, 0x41, 0x04, 0x01, 0x00)
    private val fileA = FitnessFileId.decode(idA)!!
    private val fileB = FitnessFileId.decode(idB)!!

    @Test
    fun varintEncoding() {
        assertArrayEquals(bytes(0x08, 0x96, 0x01), ProtoWriter().varint(1, 150).toByteArray())
        assertArrayEquals(bytes(0xA0, 0x06, 0x04), ProtoWriter().varint(100, 4).toByteArray())
        val negative = ProtoWriter().varint(2, -1).toByteArray()
        assertEquals(11, negative.size)
        assertEquals(-1L, ProtoReader.fields(negative).single().varint)
    }

    @Test
    fun readerHandlesAllWireTypes() {
        val msg = bytes(0x08, 0x96, 0x01, 0x12, 0x02, 0xAB, 0xCD, 0x1D, 1, 0, 0, 0, 0x21, 2, 0, 0, 0, 0, 0, 0, 0)
        val f = ProtoReader.fields(msg)
        assertEquals(listOf(1, 2, 3, 4), f.map { it.number })
        assertEquals(150L, f[0].varint)
        assertArrayEquals(bytes(0xAB, 0xCD), f[1].bytes())
        assertEquals(1L, f[2].varint)
        assertEquals(2L, f[3].varint)
        assertNull(f[0].bytes())
    }

    @Test
    fun readerRejectsMalformed() {
        assertThrows(ProtoFormatException::class.java) { ProtoReader.fields(bytes(0x08, 0x96)) }
        assertThrows(ProtoFormatException::class.java) { ProtoReader.fields(bytes(0x12, 0x05, 0x01)) }
        assertThrows(ProtoFormatException::class.java) { ProtoReader.fields(bytes(0x0B)) }
        assertThrows(ProtoFormatException::class.java) { ProtoReader.fields(bytes(0x00, 0x00)) }
    }

    @Test
    fun encodesTodayAndHistory() {
        val enc = FitnessCommandEncoder()
        assertArrayEquals(bytes(0x08, 0x08, 0x10, 0x01, 0x52, 0x04, 0x2A, 0x02, 0x08, 0x00), enc.encode(FitnessCommand.TodayIds()))
        assertArrayEquals(bytes(0x08, 0x08, 0x10, 0x01, 0x52, 0x04, 0x2A, 0x02, 0x08, 0x01), enc.encode(FitnessCommand.TodayIds(background = true)))
        assertArrayEquals(bytes(0x08, 0x08, 0x10, 0x02), enc.encode(FitnessCommand.HistoryIds))
    }

    @Test
    fun encodesFileRequests() {
        val enc = FitnessCommandEncoder()
        assertArrayEquals(bytes(0x08, 0x08, 0x10, 0x04, 0x52, 0x09, 0x1A, 0x07) + idA, enc.encode(FitnessCommand.RequestFile(fileA)))
        assertArrayEquals(
            bytes(0x08, 0x08, 0x10, 0x03, 0x52, 0x10, 0x12, 0x0E) + idA + idB,
            enc.encode(FitnessCommand.RequestFiles(listOf(fileA, fileB))),
        )
    }

    @Test
    fun confirmIsBlockedByDefault() {
        assertThrows(ConfirmBlockedException::class.java) { FitnessCommandEncoder().encode(FitnessCommand.Confirm(fileA)) }
        assertThrows(ConfirmBlockedException::class.java) {
            FitnessCommandEncoder(FitnessConfirmPolicy.DISABLED).encode(FitnessCommand.Confirm(fileA))
        }
    }

    @Test
    fun confirmEncodesOnlyWithExplicitPolicy() {
        val enc = FitnessCommandEncoder(FitnessConfirmPolicy.AFTER_LOCAL_STORE)
        assertArrayEquals(bytes(0x08, 0x08, 0x10, 0x05, 0x52, 0x09, 0x1A, 0x07) + idA, enc.encode(FitnessCommand.Confirm(fileA)))
    }

    @Test
    fun decodesIdResponses() {
        val many = FitnessResponseDecoder.decode(bytes(0x08, 0x08, 0x10, 0x01, 0x52, 0x10, 0x12, 0x0E) + idA + idB)
        assertEquals(FitnessResponse.Ids(1, listOf(fileA, fileB)), many)
        val one = FitnessResponseDecoder.decode(bytes(0x08, 0x08, 0x10, 0x02, 0x52, 0x09, 0x1A, 0x07) + idA)
        assertEquals(FitnessResponse.Ids(2, listOf(fileA)), one)
        assertEquals(FitnessResponse.Ids(2, emptyList()), FitnessResponseDecoder.decode(bytes(0x08, 0x08, 0x10, 0x02)))
    }

    @Test
    fun decodesErrorsAndForeignPackets() {
        assertEquals(FitnessResponse.Error(2, 4), FitnessResponseDecoder.decode(bytes(0x08, 0x08, 0x10, 0x02, 0xA0, 0x06, 0x04)))
        assertTrue(FitnessResponseDecoder.decode(bytes(0x08, 0x02, 0x10, 0x01)) is FitnessResponse.NotFitness)
        assertTrue(FitnessResponseDecoder.decode(bytes(0x08)) is FitnessResponse.NotFitness)
        // Seis bytes de id: no es múltiplo de 7.
        assertTrue(FitnessResponseDecoder.decode(bytes(0x08, 0x08, 0x10, 0x01, 0x52, 0x08, 0x12, 0x06, 1, 2, 3, 4, 5, 6)) is FitnessResponse.NotFitness)
    }
}
