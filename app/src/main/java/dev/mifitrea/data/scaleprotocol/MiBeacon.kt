package dev.mifitrea.data.scaleprotocol

/*
 * Anuncios MiBeacon (service data del UUID 0xFE95). Lógica pura: no escanea ni conecta.
 *
 * Disposición tomada de fuentes públicas (xiaomi-ble de Bluetooth-Devices, Apache-2.0 con origen MIT en
 * Ernst79/bleparser, y documentación de ESPHome) y de los bits de frame control que también lee la app de
 * referencia. Se ha reescrito a partir de la descripción del formato; no se copia código. Ninguna trama de la
 * unidad real se ha capturado todavía: ver PublicFormatStatus.
 *
 * Frame control (16 bits LE): b3 cifrado, b4 incluye MAC, b5 incluye capability, b6 incluye objeto, b7 mesh,
 * b8 registrado, b9 solicitado, b10–11 modo de autenticación, b12–15 versión.
 */

/** UUID de 16 bits del servicio Xiaomi en el que viajan los anuncios. */
const val MIBEACON_SERVICE_UUID16 = 0xFE95

enum class MiBeaconRejection {
    TOO_SHORT,
    MESH,
    VERSION_TOO_OLD,
    TRUNCATED,
    /** Capability con E/S (bit 0x20): su longitud no está contrastada en ninguna fuente usada. */
    UNSUPPORTED_CAPABILITY_IO,
    INVALID_MAC,
}

/**
 * Trama MiBeacon ya separada. [mac] está en orden de lectura (AA:BB:…); procede de la propia trama si la incluye,
 * o del anunciante. Ni [toString] ni ningún registro la muestran.
 */
class MiBeaconFrame internal constructor(
    val frameControl: Int,
    val productId: Int,
    val frameCounter: Int,
    mac: ByteArray,
    val capability: Int?,
    /** Bytes tras la cabecera. Si [encrypted]: carga cifrada ‖ contador extendido (3) ‖ MIC (4). */
    body: ByteArray,
    /** Bytes 2–4 de la trama (product ID LE y contador), parte del nonce. */
    header: ByteArray,
) {
    private val macBytes = mac.copyOf()
    private val bodyBytes = body.copyOf()
    private val headerBytes = header.copyOf()

    val version: Int get() = (frameControl ushr 12) and 0x0F
    val encrypted: Boolean get() = frameControl and 0x0008 != 0
    val macIncluded: Boolean get() = frameControl and 0x0010 != 0
    val capabilityIncluded: Boolean get() = frameControl and 0x0020 != 0
    val objectIncluded: Boolean get() = frameControl and 0x0040 != 0
    val mesh: Boolean get() = frameControl and 0x0080 != 0
    val registered: Boolean get() = frameControl and 0x0100 != 0
    val authMode: Int get() = (frameControl ushr 10) and 0x03

    val mac: ByteArray get() = macBytes.copyOf()
    val body: ByteArray get() = bodyBytes.copyOf()
    internal val productAndCounter: ByteArray get() = headerBytes.copyOf()

    override fun toString(): String =
        "MiBeaconFrame(v$version, product=0x%04X, counter=$frameCounter, encrypted=$encrypted, object=$objectIncluded, body=${bodyBytes.size} B)"
            .format(productId)
}

sealed interface MiBeaconParseResult {
    data class Parsed(val frame: MiBeaconFrame) : MiBeaconParseResult
    data class Rejected(val reason: MiBeaconRejection) : MiBeaconParseResult
}

object MiBeaconParser {

    /**
     * [serviceData]: bytes del service data de 0xFE95, sin el UUID. [advertiserMac]: dirección del anunciante
     * "AA:BB:CC:DD:EE:FF", usada si la trama no incluye la suya (caso de la S400 según las fuentes).
     */
    fun parse(serviceData: ByteArray, advertiserMac: String): MiBeaconParseResult {
        if (serviceData.size < 5) return MiBeaconParseResult.Rejected(MiBeaconRejection.TOO_SHORT)
        val frameControl = u16le(serviceData, 0)
        val probe = MiBeaconFrame(frameControl, 0, 0, ByteArray(6), null, ByteArray(0), ByteArray(3))
        if (probe.mesh) return MiBeaconParseResult.Rejected(MiBeaconRejection.MESH)
        if (probe.version < 2) return MiBeaconParseResult.Rejected(MiBeaconRejection.VERSION_TOO_OLD)

        var i = 5
        val mac: ByteArray
        if (probe.macIncluded) {
            if (serviceData.size < i + 6) return MiBeaconParseResult.Rejected(MiBeaconRejection.TRUNCATED)
            mac = serviceData.copyOfRange(i, i + 6).reversedArray()
            i += 6
        } else {
            mac = parseMac(advertiserMac) ?: return MiBeaconParseResult.Rejected(MiBeaconRejection.INVALID_MAC)
        }
        var capability: Int? = null
        if (probe.capabilityIncluded) {
            if (serviceData.size < i + 1) return MiBeaconParseResult.Rejected(MiBeaconRejection.TRUNCATED)
            capability = serviceData[i].toInt() and 0xFF
            i += 1
            if (capability and 0x20 != 0) return MiBeaconParseResult.Rejected(MiBeaconRejection.UNSUPPORTED_CAPABILITY_IO)
        }
        val body = serviceData.copyOfRange(i, serviceData.size)
        if (probe.objectIncluded) {
            val minimum = if (probe.encrypted) 3 + 3 + 4 else 3 // al menos una cabecera de objeto
            if (body.size < minimum) return MiBeaconParseResult.Rejected(MiBeaconRejection.TRUNCATED)
        }
        return MiBeaconParseResult.Parsed(
            MiBeaconFrame(
                frameControl = frameControl,
                productId = u16le(serviceData, 2),
                frameCounter = serviceData[4].toInt() and 0xFF,
                mac = mac,
                capability = capability,
                body = body,
                header = serviceData.copyOfRange(2, 5),
            ),
        )
    }

    /** "AA:BB:CC:DD:EE:FF" (o con guiones) → 6 bytes en orden de lectura; null si no es válida. */
    fun parseMac(text: String): ByteArray? {
        val parts = text.trim().split(':', '-')
        if (parts.size != 6 || parts.any { it.length != 2 }) return null
        return ByteArray(6) { parts[it].toIntOrNull(16)?.toByte() ?: return null }
    }

    private fun u16le(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
}

/** Objeto MiBeacon: identificador de 16 bits y sus datos. */
class MiBeaconObject(val id: Int, data: ByteArray) {
    private val bytes = data.copyOf()
    val data: ByteArray get() = bytes.copyOf()
    val size: Int get() = bytes.size
    override fun toString(): String = "MiBeaconObject(0x%04X, ${bytes.size} B)".format(id)
}

object MiBeaconObjects {
    /**
     * Separa la lista `id (u16 LE) ‖ longitud (u8) ‖ datos`. Devuelve null si algún objeto queda truncado o
     * sobran bytes sueltos: una lista parcial podría mezclar campos de objetos distintos.
     */
    fun split(plain: ByteArray): List<MiBeaconObject>? {
        val out = ArrayList<MiBeaconObject>()
        var i = 0
        while (i < plain.size) {
            if (plain.size - i < 3) return null
            val id = (plain[i].toInt() and 0xFF) or ((plain[i + 1].toInt() and 0xFF) shl 8)
            val length = plain[i + 2].toInt() and 0xFF
            val start = i + 3
            if (start + length > plain.size) return null
            out += MiBeaconObject(id, plain.copyOfRange(start, start + length))
            i = start + length
        }
        return out
    }
}

/**
 * Clave de vínculo (bindkey) de 16 bytes. La introduce el usuario; la app no la obtiene de ninguna nube. No se
 * muestra en [toString], no se registra y no participa en igualdades por contenido.
 */
class BindKey private constructor(private val bytes: ByteArray) {

    internal fun copyBytes(): ByteArray = bytes.copyOf()

    /** Sobrescribe la copia en memoria cuando ya no se necesita. */
    fun wipe() = bytes.fill(0)

    override fun toString(): String = "BindKey(oculta)"

    companion object {
        const val SIZE = 16

        fun of(bytes: ByteArray): BindKey {
            require(bytes.size == SIZE) { "la clave debe tener $SIZE bytes" }
            return BindKey(bytes.copyOf())
        }

        /** 32 cifras hexadecimales; se admiten espacios. Null si el formato no es válido (sin repetir el texto). */
        fun fromHex(text: String): BindKey? {
            val clean = text.filterNot { it.isWhitespace() }
            if (clean.length != SIZE * 2) return null
            val out = ByteArray(SIZE)
            for (i in 0 until SIZE) {
                val hi = Character.digit(clean[2 * i], 16)
                val lo = Character.digit(clean[2 * i + 1], 16)
                if (hi < 0 || lo < 0) return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return BindKey(out)
        }
    }
}

sealed interface MiBeaconDecryptResult {
    /** MIC correcto. [objects] sale de la carga descifrada. */
    class Decrypted(val objects: List<MiBeaconObject>) : MiBeaconDecryptResult {
        override fun toString() = "Decrypted(${objects.size} objetos)"
    }
    /** La etiqueta no coincide: clave equivocada (p. ej. tras volver a vincular) o trama alterada. No es una pesada vacía. */
    data object InvalidKey : MiBeaconDecryptResult
    /** La trama viaja en claro; [objects] null si no trae objeto o están mal formados. */
    class NotEncrypted(val objects: List<MiBeaconObject>?) : MiBeaconDecryptResult {
        override fun toString() = "NotEncrypted(${objects?.size} objetos)"
    }
    data class Unsupported(val reason: Reason) : MiBeaconDecryptResult {
        enum class Reason { NO_OBJECT, LEGACY_ENCRYPTION, TOO_SHORT, MALFORMED_OBJECTS }
    }
}

object MiBeaconDecryptor {

    private val AAD = byteArrayOf(0x11)
    private const val TAG = 4
    private const val EXT_COUNTER = 3

    /**
     * MiBeacon v4/v5: AES-CCM, nonce = MAC invertida (6) ‖ product ID y contador (3) ‖ contador extendido (3),
     * AAD 0x11 y MIC de 4 bytes. Las versiones 2 y 3 usan otro esquema que no se implementa.
     */
    fun decrypt(frame: MiBeaconFrame, key: BindKey): MiBeaconDecryptResult {
        if (!frame.objectIncluded) return MiBeaconDecryptResult.Unsupported(MiBeaconDecryptResult.Unsupported.Reason.NO_OBJECT)
        val body = frame.body
        if (!frame.encrypted) return MiBeaconDecryptResult.NotEncrypted(MiBeaconObjects.split(body))
        if (frame.version < 4) return MiBeaconDecryptResult.Unsupported(MiBeaconDecryptResult.Unsupported.Reason.LEGACY_ENCRYPTION)
        if (body.size < EXT_COUNTER + TAG + 1) return MiBeaconDecryptResult.Unsupported(MiBeaconDecryptResult.Unsupported.Reason.TOO_SHORT)

        val cipherEnd = body.size - EXT_COUNTER - TAG
        val nonce = nonce(frame, body.copyOfRange(cipherEnd, cipherEnd + EXT_COUNTER))
        val sealed = body.copyOfRange(0, cipherEnd) + body.copyOfRange(body.size - TAG, body.size)
        val raw = key.copyBytes()
        try {
            val plain = AesCcm.decrypt(raw, nonce, AAD, sealed, TAG) ?: return MiBeaconDecryptResult.InvalidKey
            val objects = MiBeaconObjects.split(plain)
            plain.fill(0)
            return objects?.let { MiBeaconDecryptResult.Decrypted(it) }
                ?: MiBeaconDecryptResult.Unsupported(MiBeaconDecryptResult.Unsupported.Reason.MALFORMED_OBJECTS)
        } finally {
            raw.fill(0)
        }
    }

    internal fun nonce(frame: MiBeaconFrame, extendedCounter: ByteArray): ByteArray =
        frame.mac.reversedArray() + frame.productAndCounter + extendedCounter
}
