package dev.mifitrea.data.bandprotocol.transport

import org.junit.Assert.*
import org.junit.Test

class SppVersionTest {
    private fun response(major: Int) = byteArrayOf(
        0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0, 0x40, 6, 0, 17, 0, 0,
        major.toByte(), 1, 2, 0xEF.toByte(),
    )

    @Test fun v2ByVersionPrefix() {
        for (v in listOf(2, 3, 20, 39)) assertEquals(SppQueue.V2, SppVersion.classify(response(v)))
        for (v in listOf(0, 1, 4, 12, 127, 255)) assertEquals(SppQueue.V1, SppVersion.classify(response(v)))
    }

    @Test fun unknownIsNotV1() {
        val valid = response(3)
        for (size in valid.indices) assertNull(SppVersion.classify(valid.copyOf(size)))
        for (at in listOf(0,1,2,3,4,5,6,13)) {
            val damaged = valid.copyOf()
            damaged[at] = (damaged[at].toInt() xor 1).toByte()
            assertNull(SppVersion.classify(damaged))
        }
        assertNull(SppVersion.classify(valid + valid))
        assertNull(SppVersion.classify(valid.copyOf(11).also { it[5] = 3; it[10] = 0xEF.toByte() }))
    }

    @Test fun flagsDoNotSelectAQueue() {
        for (flag in listOf(0, 64, 128, 192)) {
            assertEquals(SppQueue.V2, SppVersion.classify(response(2).also { it[4] = flag.toByte() }))
        }
    }

    @Test fun startVersionIsNotTheNegotiatedVersion() {
        val tlvs = listOf(
            L1ConfigTlv(1, byteArrayOf(1,0,0)),
            L1ConfigTlv(2, byteArrayOf(0,0xFC.toByte())),
            L1ConfigTlv(3, byteArrayOf(32,0)),
            L1ConfigTlv(4, byteArrayOf(16,39)),
        )
        val start = L1Command(L1CommandCode.START_REQ.code, tlvs)
        assertTrue(SppVersion.matchesPhoneStart(requireNotNull(L1Command.decode(start.encode()))))
        assertFalse(SppVersion.matchesPhoneStart(start.copy(config = tlvs.drop(1))))
        assertFalse(SppVersion.matchesPhoneStart(start.copy(code = L1CommandCode.START_RSP.code)))
        assertNull(SppVersion.classify(SppFrameCodec.encode(start.toFrame(1))))
    }
}
