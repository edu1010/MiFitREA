package dev.mifitrea.data.bandprotocol.crypto

import dev.mifitrea.data.bandprotocol.transport.L2Channel
import dev.mifitrea.data.bandprotocol.transport.L2OpCode
import dev.mifitrea.data.bandprotocol.transport.L2Packet

/**
 * Cifrado de la carga L2 una vez establecida la sesión. En la referencia, opcode 2 se descifra con
 * AES/CTR/NoPadding (BAND10-PROTOCOLO.md §1). Aquí solo existe la interfaz: no hay implementación real
 * porque las claves de sesión salen de la autenticación, pendiente de decisión del usuario.
 * Las implementaciones no deben registrar ni exponer el material de clave.
 */
interface SessionCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(cipher: ByteArray): ByteArray
}

/** Resultado de abrir un paquete L2. */
sealed interface L2Open {
    class Plain(val packet: L2Packet, private val data: ByteArray) : L2Open {
        fun payload(): ByteArray = data.copyOf()
    }

    /** Paquete cifrado sin sesión disponible: no se puede leer, y no es «sin datos». */
    data class NeedsSession(val packet: L2Packet) : L2Open
}

object L2Crypto {
    /** Construye un L2 cifrado (opcode WRITE_ENC) o en claro si [cipher] es null. */
    fun seal(channel: L2Channel, plain: ByteArray, cipher: SessionCipher?): L2Packet =
        if (cipher == null) L2Packet(channel, L2OpCode.WRITE, plain)
        else L2Packet(channel, L2OpCode.WRITE_ENC, cipher.encrypt(plain))

    fun open(packet: L2Packet, cipher: SessionCipher?): L2Open = when {
        !packet.isEncrypted -> L2Open.Plain(packet, packet.payload())
        cipher == null -> L2Open.NeedsSession(packet)
        else -> L2Open.Plain(packet, cipher.decrypt(packet.payload()))
    }
}
