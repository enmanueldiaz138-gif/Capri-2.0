package com.capri.assistant.ai

import java.util.concurrent.CancellationException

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

    /**
     * Llamada cancelada (STOP, sustitución o revocación de
     * consentimiento): sin resultado publicable. Evita que
     * [ConsentGatedClient.lastOutcome] conserve un estado obsoleto
     * de una llamada anterior.
     */
    object Cancelled : ExternalOutcome()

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
 * externo: mientras no haya consentimiento explícito, NINGUNA
 * petición llega al cliente decorado (se devuelve
 * [AiResult.InvalidResponse], que el núcleo traduce a fallback
 * local honesto).
 *
 * SINCRONIZACIÓN ANTE REVOCACIÓN: el cambio de consentimiento, la
 * marca de "solicitud iniciada" ([markTransmission]) y el permiso de
 * inicio de escritura de [CapriHttpClient] se serializan sobre el
 * MISLO monitor del [ConsentTransmissionCoordinator] compartido. Así:
 *
 * - Si la revocación llega ANTES de la marca, la solicitud se
 *   aborta sin transmitir nada ([CancellationException]).
 * - Si llega DESPUÉS, la solicitud ya estaba iniciada y se
 *   cancela por los medios disponibles (cancelPending() +
 *   comprobación del contador de cancelaciones antes de
 *   escribir).
 * - Una solicitud cancelada jamás se publica como respuesta (la
 *   cancelación no se convierte en error de red ni en fallback
 *   engañoso).
 * - Toda solicitud nueva tras la revocación se bloquea aquí.
 *
 * También registra el [lastOutcome] genérico de cada llamada
 * para que la interfaz pueda mostrar el estado sin exponer datos
 * sensibles.
 */
class ConsentGatedClient(
    private val delegate: CapriAiClient
) : CapriAiClient {

    /**
     * Punto ÚNICO de sincronización con la capa de transmisión: el
     * cambio de consentimiento y el permiso de inicio de escritura se
     * serializan sobre su monitor (ver
     * [ConsentTransmissionCoordinator]). El coordinador es el del
     * cliente HTTP cuando lo hay; propio para delegados de prueba.
     */
    private val coordinator: ConsentTransmissionCoordinator =
        (delegate as? CapriHttpClient)?.coordinator
            ?: ConsentTransmissionCoordinator()

    /** Boleto de la llamada actual, por hilo de ejecución. */
    private val ticket = ThreadLocal<Long?>()

    @Volatile
    var lastOutcome: ExternalOutcome = ExternalOutcome.None
        private set

    init {
        coordinator.attachConsent()
        if (delegate is CapriHttpClient) {
            // El guardia vive en la capa de transmisión para que
            // la comprobación sea atómica frente a la revocación.
            delegate.sendGuard = { markTransmission() }
        }
    }

    /** Autoriza el uso del motor externo (tras el aviso previo). */
    fun grant() {
        coordinator.grant()
    }

    /**
     * Revoca el consentimiento: impide que comiencen nuevas
     * transmisiones y cancela las que estén en vuelo. El cambio
     * efectivo del consentimiento ([ConsentTransmissionCoordinator.revoke])
     * y las marcas de cancelación del cliente ([CapriHttpClient.cancelPending])
     * comparten el monitor del coordinador con el permiso de escritura:
     * no existe ventana entre revocación y autorización.
     */
    fun revoke() {
        coordinator.revoke()
        if (delegate is CapriHttpClient) {
            delegate.cancelPending()
        }
    }

    fun isGranted(): Boolean = coordinator.isGranted()

    override fun ask(request: AiRequest): AiResult {
        val currentTicket = coordinator.beginRequest()
        if (currentTicket == null) {
            lastOutcome = ExternalOutcome.Blocked
            return AiResult.InvalidResponse
        }
        ticket.set(currentTicket)
        val result = try {
            when (delegate) {
                is CapriHttpClient ->
                    // sendGuard (markTransmission) se ejecuta
                    // dentro de ask(), antes de la conexión.
                    delegate.ask(request)
                else -> {
                    // Delegados sin capa de transmisión (pruebas):
                    // comprobación inmediata antes de delegar.
                    if (coordinator.isRevoked(currentTicket)) {
                        lastOutcome = ExternalOutcome.Blocked
                        return AiResult.InvalidResponse
                    }
                    delegate.ask(request)
                }
            }
        } catch (cancelled: CancellationException) {
            // Estado honesto: la llamada no tuvo resultado. Nunca
            // conservar el outcome de una llamada anterior.
            lastOutcome = ExternalOutcome.Cancelled
            throw cancelled
        } finally {
            ticket.remove()
        }
        lastOutcome = when (result) {
            is AiResult.Success -> ExternalOutcome.Success
            AiResult.Timeout -> ExternalOutcome.Timeout
            AiResult.NetworkError -> ExternalOutcome.NetworkError
            is AiResult.HttpError -> ExternalOutcome.HttpError(result.code)
            AiResult.InvalidResponse -> ExternalOutcome.InvalidResponse
        }
        return result
    }

    /**
     * Punto CRÍTICO de la sincronización: comprueba el
     * consentimiento y marca la solicitud como iniciada en un
     * solo paso, devolviendo su BOLETO (la generación de
     * consentimiento que autorizó el inicio). Si la revocación
     * llegó primero, se aborta sin transmitir nada.
     */
    private fun markTransmission(): Long {
        return coordinator.markTransmission(ticket.get())
    }
}
