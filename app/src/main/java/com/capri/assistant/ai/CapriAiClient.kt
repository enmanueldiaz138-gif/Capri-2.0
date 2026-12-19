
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
 * CONTRATO PARA EL PUENTE (Cloudflare Worker):
 * - Petición: [AiRequest] con tres campos separados: `message`
 *   (turno actual), `history` (diálogo reciente de la sesión,
 *   limitado) y `context` (información contextual autorizada).
 * - Respuesta: [AiResult.Success] con texto NO vacío y de como
 *   máximo [MAX_REPLY_LENGTH] caracteres. Un texto vacío, con
 *   exceso de longitud o malformado debe devolverse como
 *   [AiResult.InvalidResponse].
 * - Fallos: sin respuesta a tiempo → [AiResult.Timeout]; error
 *   de conexión → [AiResult.NetworkError]; código HTTP de error
 *   → [AiResult.HttpError]; cualquier otro caso →
 *   [AiResult.InvalidResponse]. No se lanzan excepciones por
 *   fallos de red o de servidor.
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
 * Longitud máxima, en caracteres, del texto de una respuesta
 * del motor ([AiResult.Success]).
 *
 * ~4000 caracteres: bastante para cualquier respuesta
 * conversacional y suficiente para acotar el tamaño que puede
 * llegar al chat y al contexto temporal. Una respuesta mayor se
 * trata como [AiResult.InvalidResponse] (fallback local).
 */
const val MAX_REPLY_LENGTH: Int = 4000

/**
 * Cantidad máxima de turnos incluidos en [AiRequest.history].
 */
const val MAX_HISTORY_TURNS: Int = 10

/**
 * Longitud máxima, en caracteres, del texto de cada turno del
 * historial. Los turnos más largos se truncan.
 */
const val MAX_TURN_LENGTH: Int = 1000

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
 * Autor de un turno del historial conversacional.
 */
enum class AiTurnAuthor {
    /** Mensaje del usuario. */
    USER,

    /** Respuesta de Capri. */
    CAPRI
}

/**
 * Turno del diálogo reciente de la sesión actual.
 *
 * @param author quién escribió el turno.
 * @param text texto del turno, como máximo [MAX_TURN_LENGTH]
 *   caracteres (los turnos mayores se truncan antes de enviarse).
 */
data class AiTurn(
    val author: AiTurnAuthor,
    val text: String
)

/**
 * Petición al motor de inteligencia.
 *
 * Los tres campos están claramente separados y el puente
 * (Cloudflare Worker) debe tratarlos por separado:
 *
 * @param message mensaje ACTUAL del usuario, el que hay que
 *   responder.
 * @param history diálogo reciente de la sesión ACTUAL para dar
 *   continuidad a la conversación: solo turnos del usuario y de
 *   Capri (`AiTurn`), en orden cronológico (del más antiguo al
 *   más reciente), como máximo [MAX_HISTORY_TURNS] turnos y
 *   [MAX_TURN_LENGTH] caracteres por turno. Es memoria VOLÁTIL
 *   de la sesión: nunca incluye información de sesiones
 *   anteriores ni persiste entre reinicios (no hay memoria
 *   permanente). Tampoco incluye notas internas de Capri
 *   (observaciones, propuestas, aprendizajes): eso viaja, si
 *   está autorizado, en [context].
 * @param context información contextual AUTORIZADA y pertinente
 *   para dar voz y coherencia a Capri: identidad protegida,
 *   rasgos, estilo, límites y datos de los módulos que ya
 *   pasaron los controles de consentimiento. No debe mezclarse
 *   con el diálogo ([history]) ni sustituirlo.
 */
data class AiRequest(
    val message: String,
    val history: List<AiTurn> = emptyList(),
    val context: String = ""
)

/**
 * Resultado del motor de inteligencia.
 *
 * Todo estado que no sea [Success] provoca fallback al motor
 * local de Capri, marcado como [CapriReplyOrigin.LOCAL_ENGINE].
 */
sealed class AiResult {

    /**
     * Respuesta válida del modelo.
     *
     * Contrato: `text` no debe estar vacío ni superar
     * [MAX_REPLY_LENGTH] caracteres. Un texto que incumpla estas
     * condiciones debe devolverse como [InvalidResponse].
     * (El núcleo lo vuelve a validar como defensa.)
     */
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
