package com.capri.assistant.ai

/**
 * Dependencia SIMULADA de Play Integrity para pruebas: fuente de
 * tokens inyectable. Registra los hashes que le pasa el cliente
 * para poder verificar que son los del cuerpo EXACTO transmitido.
 */
class FakeIntegrity(
    private val token: String? = "token-integridad-simulado"
) : CapriIntegrityTokenSource {

    /** Último hash recibido (para verificación). */
    var lastRequestHash: String? = null
        private set

    /** Número de peticiones de token recibidas. */
    var requests: Int = 0
        private set

    override fun tokenFor(requestHash: String): String? {
        requests += 1
        lastRequestHash = requestHash
        return token
    }
}
