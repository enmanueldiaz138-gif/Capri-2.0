
package com.capri.assistant.ai

/**
 * CAPRI AI — CONTRATOS DEL MOTOR DE INTELIGENCIA (Etapa 1).
 *
 * Capri conserva su identidad, personalidad y control local:
 * un motor externo (futuro Grok vía Cloudflare Worker) es solo
 * el MOTOR DE INTELIGENCIA que aporta el TEXTO de las respuestas.
 * El ánimo, la expresión, la seguridad y la autorización de
 * acciones siguen siendo decisiones locales de CapriCore.
 *
 * IMPORTANTE:
 * - La conexión real está DESACTIVADA por defecto: CapriCore solo
 *   usa un motor externo si se le inyecta explícitamente un
 *   [CapriAiClient].
 * - Un fallback local NUNCA se presenta como respuesta del motor
 *   externo: cada respuesta indica su origen ([CapriReplyOrigin]).
 * - Ninguna clave o secreto vive en la aplicación: la clave del
 *   motor externo pertenece al puente del servidor (Cloudflare
 *   Worker), nunca al APK.
 * - Este contrato es de ejecución bloqueante: los llamadores son
 *   responsables de ejecutarlo fuera del hilo principal cuando
 *   llegue la implementación real (Etapa 3).
 */

/**
 * Origen real de la respuesta mostrada al usuario.
 *
 * El fallback local jamás se etiqueta como AI_ENGINE.
 */
enum class CapriReplyOrigin {
    /** Motor local de personalidad (CapriPersonality.respond). */
    LOCAL_ENGINE,

    /** Motor de inteligencia externo (futuro Grok vía Worker). */
    AI_ENGINE
}

/**
 * Petición al motor de inteligencia.
 *
 * @param message mensaje del usuario.
 * @param context contexto operativo de Capri (identidad protegida,
 *   rasgos, estilo y límites; solo datos ya consentidos).
 */
data class AiRequest(
    val message: String,
    val context: String = ""
)

/**
 * Resultado del motor de inteligencia.
 *
 * Todo estado que no sea [Success] provoca fallback al motor
 * local de Capri, marcado como [CapriReplyOrigin.LOCAL_ENGINE].
 */
sealed class AiResult {

    /** Respuesta válida del modelo. */
    data class Success(
        val text: String
    ) : AiResult()

    /** El motor no respondió dentro del tiempo de espera. */
    object Timeout : AiResult()

    /** Error de conexión o de red. */
    object NetworkError : AiResult()

    /** El servidor respondió con un código HTTP de error. */
    data class HttpError(
        val code: Int
    ) : AiResult()

    /** Respuesta vacía, malformada o fuera de contrato. */
    object InvalidResponse : AiResult()
}

/**
 * Cliente del motor de inteligencia externo.
 *
 * En la Etapa 1 solo existe [FakeCapriAiClient] (pruebas) y la
 * conexión real permanece desactivada. La implementación con
 * Cloudflare Worker llega en la Etapa 3.
 */
interface CapriAiClient {

    /**
     * Solicita una respuesta de texto al motor de inteligencia.
     *
     * Debe ser tolerante a fallos: nunca debe lanzar excepciones
     * por problemas de red o de servidor (se representan como
     * estados de [AiResult]).
     */
    fun ask(request: AiRequest): AiResult
}
