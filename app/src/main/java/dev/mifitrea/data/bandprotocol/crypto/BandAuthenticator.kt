package dev.mifitrea.data.bandprotocol.crypto

/**
 * Punto de extensión para la autenticación con la pulsera. SIN IMPLEMENTAR a propósito.
 *
 * La referencia deriva las claves de sesión a partir de `DeviceInfo.token` de la vinculación
 * (BAND10-PROTOCOLO.md §3). Obtener ese token o crear una vinculación propia es una decisión pendiente
 * del usuario (BAND10.md). Hasta entonces no debe existir ninguna implementación que derive claves,
 * busque tokens o hable con la pulsera.
 */
interface BandAuthenticator {
    fun authenticate(): BandAuthResult
}

sealed interface BandAuthResult {
    class Authenticated(val cipher: SessionCipher) : BandAuthResult
    data class Unavailable(val reason: BandAuthUnavailable) : BandAuthResult
}

enum class BandAuthUnavailable {
    /** El usuario no ha decidido cómo obtener el secreto de vinculación. */
    PENDING_USER_DECISION,
    /** La pulsera respondió que no está vinculada (error 4 en la referencia). */
    DEVICE_NOT_BOUND,
    /** La firma de la pulsera no coincide. */
    SIGNATURE_MISMATCH,
}
