package dev.mifitrea.data.bandprotocol.transport

/**
 * Reconstruye tramas L1 a partir de bytes recibidos en trozos arbitrarios, como `packetAssemble` de la
 * referencia: busca A5 A5, descarta un byte y resincroniza si el magic no coincide, espera `len + 8`
 * bytes y, si el CRC o el tipo fallan, descarta un byte y vuelve a buscar.
 *
 * Más estricto que la referencia: limita la carga aceptada a [maxPayload] (una longitud mayor se trata como
 * cabecera falsa) y cuenta los bytes descartados. No es seguro entre hilos.
 */
class SppStreamAssembler(private val maxPayload: Int = DEFAULT_MAX_PAYLOAD) {
    init {
        require(maxPayload in 0..SppFrameCodec.MAX_PAYLOAD)
    }

    private var buffer = ByteArray(0)

    /** Bytes descartados durante la resincronización desde la creación. */
    var discardedBytes: Long = 0
        private set

    /** Tramas rechazadas por CRC o tipo desconocido desde la creación. */
    var rejectedFrames: Int = 0
        private set

    val pendingBytes: Int get() = buffer.size

    /** Añade [chunk] (se copia) y devuelve las tramas completas en orden. */
    fun feed(chunk: ByteArray): List<SppFrame> {
        buffer += chunk
        val frames = ArrayList<SppFrame>()
        var pos = 0
        while (buffer.size - pos >= 2) {
            if (!SppFrameCodec.hasMagic(buffer, pos)) {
                pos++
                discardedBytes++
                continue
            }
            if (buffer.size - pos < SppFrameCodec.HEADER_LENGTH) break
            val length = SppFrameCodec.u16(buffer, pos + 4)
            if (length > maxPayload) {
                pos++
                discardedBytes++
                continue
            }
            if (buffer.size - pos < SppFrameCodec.HEADER_LENGTH + length) break
            when (val result = SppFrameCodec.decodeAt(buffer, pos, length)) {
                is SppDecode.Ok -> {
                    frames += result.frame
                    pos += SppFrameCodec.HEADER_LENGTH + length
                }
                is SppDecode.Error -> {
                    rejectedFrames++
                    pos++
                    discardedBytes++
                }
            }
        }
        // Un único byte suelto que no es A5 no puede iniciar una cabecera.
        if (buffer.size - pos == 1 && (buffer[pos].toInt() and 0xFF) != SppFrameCodec.MAGIC_BYTE) {
            pos++
            discardedBytes++
        }
        buffer = buffer.copyOfRange(pos, buffer.size)
        return frames
    }

    fun reset() {
        buffer = ByteArray(0)
    }

    companion object {
        /** Holgado respecto a los tamaños HCI observados (hasta 922 B). Hipótesis: ajustar al MPS negociado. */
        const val DEFAULT_MAX_PAYLOAD = 4096
    }
}
