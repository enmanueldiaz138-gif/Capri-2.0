package com.capri.assistant.ai

/**
 * CONSENTIMIENTO EXPLÍCITO PARA EL MOTOR EXTERNO (Etapa 5).
 *
 * Este es el ÚNICO mecanismo de consentimiento para enviar datos
 * al motor externo (Grok vía Cloudflare Worker). Es DISTINTO del
 * consentimiento de aprendizaje local (módulos de aprendizaje e
 * intereses): confirmar un aprendizaje local NUNCA habilita el
 * envío al motor externo, y viceversa.
 *
 * DECISIÓN DE PERSISTENCIA: el consentimiento es VOLÁTIL de
 * sesión. NO persiste entre reinicios de la aplicación: al
 * crear una nueva sesión, el motor externo vuelve a estar
 * desactivado y hay que autorizarlo de nuevo. Esto es coherente
 * con la ausencia de memoria permanente y con el principio de
 * minimizar lo que sobrevive fuera del control del usuario.
 *
 * MIENTRAS NO HAYA CONSENTIMIENTO, el decorador
 * [ConsentGatedClient] impide que salga cualquier solicitud: la
 * aplicación funciona exclusivamente con el motor local.
 */

/**
 * Aviso previo obligatorio que el usuario debe ver ANTES de
 * autorizar el motor externo.
 */
const val EXTERNAL_CONSENT_NOTICE: String =
    "AL AUTORIZAR EL MOTOR EXTERNO:\n" +
        "• Tu mensaje actual se transmite al Cloudflare Worker y a " +
        "Grok (xAI) para generar el texto de la respuesta.\n" +
        "• También puede transmitirse el diálogo reciente de esta " +
        "sesión (historial volátil limitado).\n" +
        "• Tus datos personales separados por CapriCore (intereses, " +
        "experiencias y aprendizajes) NO se envían nunca.\n" +
        "• El proveedor externo puede aplicar sus propias políticas " +
        "de retención (xAI conserva las solicitudes hasta 30 días " +
        "por defecto).\n" +
        "El consentimiento puede revocarse en cualquier momento y " +
        "no persiste entre reinicios de la app. El consentimiento " +
        "para el aprendizaje local no autoriza este envío."

/** Motor que genera el texto de una respuesta. */
enum class CapriEngine {
    /** Motor local de personalidad (CapriPersonality.respond). */
    LOCAL,

    /** Motor de inteligencia externo (Grok vía Worker). */
    GROK
}

/**
 * Resultado genérico de una llamada al motor externo, para
 * mostrar estados de error SIN información sensible (nunca
 * mensajes, historiales, tokens ni cuerpos de respuesta).
 */
sealed class ExternalOutcome {
    /** Sin llamada realizada todavía. */
    object None : ExternalOutcome()

    /** Llamada correcta con respuesta válida. */
    object Success : ExternalOutcome()

    /** Bloqueada por falta de consentimiento externo. */
    object Blocked : ExternalOutcome()

    /** Sin respuesta a tiempo. */
    object Timeout : ExternalOutcome()

    /** Error de conexión o de red. */
    object NetworkError : ExternalOutcome()

    /** El servidor respondió con un código HTTP de error. */
    data class HttpError(val code: Int) : ExternalOutcome()

    /** Respuesta vacía, malformada o fuera de contrato. */
    object InvalidResponse : ExternalOutcome()
}

/**
 * Decorador de [CapriAiClient] que impone el consentimiento
 * externo: mientras [isGranted] no sea true, NINGUNA petición
 * llega al cliente decorado (se devuelve [AiResult.InvalidResponse],
 * que el núcleo traduce a fallback local honesto).
 *
 * También registra el [lastOutcome] genérico de cada llamada
 * para que la interfaz pueda mostrar el estado sin exponer datos
 * sensibles.
 */
class ConsentGatedClient(
    private val delegate: CapriAiClient,
    private val isGranted: () -> Boolean
) : CapriAiClient {

    @Volatile
    var lastOutcome: ExternalOutcome = ExternalOutcome.None
        private set

    override fun ask(request: AiRequest): AiResult {
        if (!isGranted()) {
            lastOutcome = ExternalOutcome.Blocked
            return AiResult.InvalidResponse
        }
        val result = delegate.ask(request)
        lastOutcome = when (result) {
            is AiResult.Success -> ExternalOutcome.Success
            AiResult.Timeout -> ExternalOutcome.Timeout
            AiResult.NetworkError -> ExternalOutcome.NetworkError
            is AiResult.HttpError -> ExternalOutcome.HttpError(result.code)
            AiResult.InvalidResponse -> ExternalOutcome.InvalidResponse
        }
        return result
    }
}
