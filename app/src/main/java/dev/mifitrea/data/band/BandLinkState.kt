package dev.mifitrea.data.band

/**
 * Estado del enlace con la Xiaomi Smart Band 10 visto desde el teléfono. Sólo lectura: no se
 * escanea, no se conecta y no se toca el vínculo.
 */
enum class BandLinkState {
    /** El teléfono no tiene Bluetooth o no hay adaptador. */
    UNSUPPORTED,

    /** Falta BLUETOOTH (API ≤ 30) o BLUETOOTH_CONNECT (API ≥ 31), o se ha retirado. */
    PERMISSION_REQUIRED,

    /** Bluetooth apagado o en transición. */
    OFF,

    /** Ningún dispositivo vinculado con el nombre de la Band 10. */
    NOT_FOUND,

    /** Vinculada, sin prueba de conexión ni de desconexión. Un vínculo no implica conexión. */
    BONDED,

    /** Conexión comprobada: consulta pública de la API 37+, GATT o ACL observado. */
    CONNECTED,

    /** Desconexión comprobada: consulta pública de la API 37+ o ACL observado. */
    DISCONNECTED,

    /** Más de un dispositivo vinculado coincide: no se elige ninguno. */
    AMBIGUOUS,

    /** Error de la plataforma al consultar. */
    UNAVAILABLE,
}
