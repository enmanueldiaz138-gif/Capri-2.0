
package com.capri.assistant

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriAiConfig
import com.capri.assistant.ai.CapriHttpClient
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.core.CapriCore
import com.capri.assistant.core.CapriTurn
import com.capri.assistant.expression.CapriExpressionState
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicLong

/**
 * MODELO DEL CHAT DE CAPRI.
 *
 * Un mensaje del usuario y una respuesta de Capri.
 */

enum class ChatAuthor {
    USER,
    CAPRI
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val author: ChatAuthor,
    val text: String,
    val mood: CapriMood? = null,
    val expression: CapriExpressionState? = null,
    /**
     * Origen real de la respuesta: la aplicación puede distinguir
     * en todo momento el motor local del motor externo. Un fallback
     * local jamás aparece como respuesta del motor externo.
     */
    val origin: CapriReplyOrigin? = null
)

/**
 * ESTADO DE LA SESIÓN DE CONVERSACIÓN.
 *
 * Vive en un ViewModel: el historial sobrevive a la recreación
 * de la Activity (rotación de pantalla y otros cambios de
 * configuración), pero es memoria volátil — NO hay persistencia
 * permanente ni se conservan conversaciones entre reinicios de
 * la aplicación. La memoria permanente pertenece a una etapa
 * posterior.
 *
 * La generación de respuestas se delega en CapriCore.generateReply:
 * una sola respuesta por turno, con la voz de la personalidad y la
 * expresión reconciliada por el núcleo.
 *
 * CONCURRENCIA (Etapa 4): CapriCore.generateReply es síncrono y
 * CapriHttpClient.ask() es bloqueante, así que la generación se
 * ejecuta SIEMPRE fuera del hilo principal y el resultado se
 * publica en el hilo principal. Reglas:
 *
 * - Un solo turno en vuelo: un mensaje nuevo SUSTITUYE a la
 *   solicitud pendiente (se cancela y su resultado se descarta);
 *   solo el turno más reciente recibe respuesta. Así un resultado
 *   antiguo jamás sobrescribe ni se cuela en la conversación nueva.
 * - STOP y la limpieza de sesión cancelan la solicitud en vuelo y
 *   su resultado se descarta (la cancelación se propaga hasta el
 *   cliente y no se convierte en fallback).
 * - Nunca se registran en logs mensajes, historial, contexto ni
 *   respuestas.
 */
class CapriChatViewModel(
    /**
     * Motor de inteligencia externo (para pruebas o inyección
     * explícita). Si es null, se construye desde [CapriAiConfig]
     * solo cuando hay endpoint configurado; sin endpoint la
     * conexión queda DESACTIVADA y todo es motor local.
     */
    private val aiClientOverride: CapriAiClient? = null,
    /**
     * Ejecutor de la generación de respuestas. Por defecto, un
     * hilo de fondo propio. Las pruebas pueden inyectar un
     * ejecutor directo para comportamiento determinista.
     */
    executor: Executor? = null
) : ViewModel() {

    /** Cliente efectivo: el inyectado o el configurado (puede ser null). */
    private val aiClient: CapriAiClient? =
        aiClientOverride ?: buildConfiguredClient()

    val core = CapriCore(aiClient = aiClient)

    val messages = mutableStateListOf<ChatMessage>()

    val expression =
        mutableStateOf(CapriExpressionState.NORMAL)

    val status =
        mutableStateOf("Sistemas en línea.")

    private val ownsExecutor = executor == null
    private val replyExecutor: Executor = executor
        ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "capri-reply").apply { isDaemon = true }
        }

    /** Generación actual: los resultados antiguos se descartan. */
    private val generation = AtomicLong(0)

    private val lock = Any()
    private var pendingReply: FutureTask<*>? = null

    init {
        addGreeting()
    }

    private fun addGreeting() {
        messages.add(
            ChatMessage(
                author = ChatAuthor.CAPRI,
                text = "Sistemas en línea. Soy Capri, tu asistente digital. " +
                    "Todavía estoy evolucionando, así que no esperes " +
                    "que haga magia... todavía.",
                mood = CapriMood.NORMAL,
                expression = CapriExpressionState.NORMAL
            )
        )
    }

    /**
     * Procesa el mensaje del usuario y añade la respuesta
     * única de Capri al historial.
     *
     * La generación corre en segundo plano: este método no
     * bloquea el hilo principal (no espera la red ni el modelo).
     */
    fun sendMessage(text: String) {

        val trimmed = text.trim()

        if (trimmed.isEmpty()) return

        messages.add(
            ChatMessage(author = ChatAuthor.USER, text = trimmed)
        )

        // Un mensaje nuevo sustituye la solicitud en vuelo: la
        // anterior se cancela y su resultado nunca se publica.
        val myGeneration = supersedePending()

        val task = FutureTask<Void?>({
            val turn = try {
                core.generateReply(trimmed)
            } catch (cancelled: CancellationException) {
                // Cancelación propagada hasta aquí: el turno se
                // abandona sin publicarse (sin fallback).
                null
            } catch (unexpected: Exception) {
                // Un fallo inesperado jamás rompe la sesión.
                null
            }
            if (turn != null) {
                publishTurn(turn, myGeneration)
            }
            null
        }, null)

        synchronized(lock) {
            pendingReply = task
        }

        try {
            replyExecutor.execute(task)
        } catch (rejected: Exception) {
            // Ejecutor cerrado (ViewModel destruido): sin respuesta.
            synchronized(lock) { pendingReply = null }
        }
    }

    /**
     * Publica el turno en el hilo principal solo si sigue siendo
     * el turno vigente (ningún resultado antiguo sobrescribe la
     * conversación nueva).
     */
    private fun publishTurn(turn: CapriTurn, myGeneration: Long) {
        runOnMain {
            if (myGeneration != generation.get()) return@runOnMain

            messages.add(
                ChatMessage(
                    author = ChatAuthor.CAPRI,
                    text = turn.replyText,
                    mood = turn.mood,
                    expression = turn.expression,
                    origin = turn.origin
                )
            )

            expression.value = turn.expression
            status.value =
                "Intención detectada: ${turn.reasoning.intent.name}"
        }
    }

    /**
     * Cancela la solicitud en vuelo y devuelve el nuevo
     * identificador de generación. Los resultados anteriores
     * quedan invalidados.
     */
    private fun supersedePending(): Long {
        val myGeneration = generation.incrementAndGet()
        val previous = synchronized(lock) {
            val current = pendingReply
            pendingReply = null
            current
        }
        previous?.cancel(true)
        cancelInFlightClient()
        return myGeneration
    }

    /** Cancela la petición HTTP en vuelo, si el cliente lo soporta. */
    private fun cancelInFlightClient() {
        if (aiClient is CapriHttpClient) {
            aiClient.cancelPending()
        }
    }

    /**
     * STOP: cancela las acciones pendientes sin ejecutar y, si hay
     * una solicitud de respuesta en vuelo, la cancela también (su
     * resultado se descarta).
     */
    fun stopActions() {

        val inFlight = synchronized(lock) {
            pendingReply?.takeIf { !it.isDone } != null
        }
        supersedePending()

        val stopped = core.stopPendingActions()

        status.value = when {
            inFlight && stopped == 0 ->
                "Solicitud en curso cancelada."
            inFlight ->
                "Solicitud en curso cancelada. $stopped acción(es) pendiente(s) cancelada(s)."
            stopped == 0 ->
                "No hay acciones pendientes."
            else ->
                "$stopped acción(es) pendiente(s) cancelada(s)."
        }
    }

    /**
     * Limpia el contexto temporal de la sesión y el historial
     * visible. NO elimina aprendizajes, intereses, experiencias
     * ni propuestas: esos módulos se conservan.
     *
     * Toda solicitud en vuelo se cancela: su resultado no puede
     * colarse en la sesión nueva.
     */
    fun clearSession() {

        supersedePending()

        core.clearSessionContext()

        messages.clear()
        expression.value = CapriExpressionState.NORMAL
        status.value = "Contexto de sesión limpiado."

        messages.add(
            ChatMessage(
                author = ChatAuthor.CAPRI,
                text = "Contexto temporal limpiado. " +
                    "Empezamos una sesión nueva.",
                mood = CapriMood.NORMAL,
                expression = CapriExpressionState.NORMAL
            )
        )
    }

    override fun onCleared() {
        supersedePending()
        if (ownsExecutor && replyExecutor is ExecutorService) {
            replyExecutor.shutdownNow()
        }
        super.onCleared()
    }

    /**
     * Construye el cliente real desde la configuración, solo si
     * hay endpoint configurado. Sin endpoint (por defecto), la
     * conexión queda desactivada.
     */
    private fun buildConfiguredClient(): CapriAiClient? {
        val endpoint = CapriAiConfig.ENDPOINT.trim()
        if (endpoint.isEmpty()) return null
        return CapriHttpClient(
            endpoint = endpoint,
            appToken = CapriAiConfig.APP_TOKEN
        )
    }

    /**
     * Publica en el hilo principal. En pruebas JVM sin Looper
     * real se ejecuta en el hilo actual.
     */
    private fun runOnMain(block: () -> Unit) {
        val posted = runCatching {
            Handler(Looper.getMainLooper()).post(block)
        }.isSuccess
        if (!posted) {
            block()
        }
    }
}
