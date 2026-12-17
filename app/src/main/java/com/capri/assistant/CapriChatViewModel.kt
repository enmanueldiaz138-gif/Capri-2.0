
package com.capri.assistant

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.core.CapriCore
import com.capri.assistant.expression.CapriExpressionState
import java.util.UUID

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
 */
class CapriChatViewModel : ViewModel() {

    val core = CapriCore()

    val messages = mutableStateListOf<ChatMessage>()

    val expression =
        mutableStateOf(CapriExpressionState.NORMAL)

    val status =
        mutableStateOf("Sistemas en línea.")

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
     */
    fun sendMessage(text: String) {

        val trimmed = text.trim()

        if (trimmed.isEmpty()) return

        messages.add(
            ChatMessage(author = ChatAuthor.USER, text = trimmed)
        )

        val turn = core.generateReply(trimmed) ?: return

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

    /**
     * STOP: cancela las acciones pendientes sin ejecutar.
     */
    fun stopActions() {

        val stopped = core.stopPendingActions()

        status.value = if (stopped == 0) {
            "No hay acciones pendientes."
        } else {
            "$stopped acción(es) pendiente(s) cancelada(s)."
        }
    }

    /**
     * Limpia el contexto temporal de la sesión y el historial
     * visible. NO elimina aprendizajes, intereses, experiencias
     * ni propuestas: esos módulos se conservan.
     */
    fun clearSession() {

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
}
