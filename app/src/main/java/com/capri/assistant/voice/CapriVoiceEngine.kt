package com.capri.assistant.voice

/**
 * MOTOR DE VOZ — abstracción (Etapa 9.9A).
 *
 * Capa mínima sobre el TTS del dispositivo. Reglas del diseño:
 *  - SOLO voces LOCALES del dispositivo: jamás una voz que requiera
 *    conexión de red.
 *  - SOLO español local: no se cambia automáticamente a otro idioma.
 *  - Ningún texto sale del dispositivo por esta capa: no hay
 *    servicios externos de voz.
 *  - Inyectable para pruebas (fake determinista).
 */
interface CapriVoiceEngine {

    /** Disponibilidad del motor y de las voces locales. */
    enum class Availability {
        /** Voz española local disponible. */
        AVAILABLE,
        /** Motor ausente, roto o sin voz española local. */
        UNAVAILABLE,
        /** Solo existen voces españolas que requieren red: no se usan. */
        ONLY_NETWORK_VOICES
    }

    /**
     * Prepara el motor de forma asíncrona. Llama exactamente una vez
     * a [onResult] con el resultado.
     */
    fun initialize(onResult: (Availability) -> Unit)

    /**
     * Locuta [text] con el identificador [utteranceId]. Devuelve
     * `true` si la locución ha comenzado. [onDone] se invoca una sola
     * vez cuando esa locución termina (nunca por locuciones ajenas).
     */
    fun speak(text: String, utteranceId: String, onDone: (String) -> Unit): Boolean

    /** Detiene inmediatamente cualquier locución en curso. */
    fun stop()

    /** Libera los recursos del motor (idempotente). */
    fun shutdown()
}

/**
 * Motor nulo: sin contexto no hay voz. La voz queda desactivada y
 * cualquier intento de locución es inofensivo.
 */
object NoVoiceEngine : CapriVoiceEngine {
    override fun initialize(onResult: (CapriVoiceEngine.Availability) -> Unit) {
        onResult(CapriVoiceEngine.Availability.UNAVAILABLE)
    }

    override fun speak(
        text: String,
        utteranceId: String,
        onDone: (String) -> Unit
    ): Boolean = false

    override fun stop() = Unit

    override fun shutdown() = Unit
}
