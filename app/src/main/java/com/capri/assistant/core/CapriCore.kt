
package com.capri.assistant.core

import java.util.UUID

import com.capri.assistant.CapriMood
import com.capri.assistant.CapriPersonality as CapriVoice
import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.AiTurn
import com.capri.assistant.ai.AiTurnAuthor
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.MAX_REPLY_LENGTH
import com.capri.assistant.ai.MAX_HISTORY_TURNS
import com.capri.assistant.ai.MAX_TURN_LENGTH
import com.capri.assistant.values.CapriValues
import kotlin.coroutines.cancellation.CancellationException
import com.capri.assistant.personality.CapriPersonality
import com.capri.assistant.reasoning.CapriReasoning
import com.capri.assistant.reasoning.CapriAnalysis
import com.capri.assistant.expression.CapriExpression
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.interests.CapriInterest
import com.capri.assistant.interests.InterestSource
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.initiative.CapriProposal
import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.activity.CapriActivityTask
import com.capri.assistant.activity.CapriTaskStatus
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.experience.CapriExperienceEntry
import com.capri.assistant.experience.ExperienceType
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.CapriLearningEntry
import com.capri.assistant.learning.LearningSubject
import com.capri.assistant.learning.LearningStatus
import com.capri.assistant.conversation.CapriConversationalIntelligence
import com.capri.assistant.conversation.ConversationObservation
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.context.CapriContextEntry
import com.capri.assistant.context.ContextType

/**
 * CAPRI CORE 2.2
 *
 * Núcleo coordinador de los módulos de CAPRI.
 *
 * Centraliza el acceso a identidad, personalidad,
 * razonamiento, contexto, intereses, aprendizaje,
 * experiencias, iniciativa y actividades.
 *
 * Motor de inteligencia externo (Etapa 1: solo contratos):
 * [aiClient] se inyecta por dependencia y está DESACTIVADO
 * por defecto. Sin cliente, todo se genera con el motor local.
 * Con cliente, el texto puede provenir del motor externo, pero
 * el ánimo, la expresión, la seguridad y la autorización de
 * acciones siguen siendo siempre decisiones locales, y cada
 * respuesta indica su origen real ([CapriReplyOrigin]).
 *
 * No ejecuta tareas de fondo por sí mismo.
 * No aprende ni guarda experiencias automáticamente.
 * No sustituye la autorización del usuario.
 */

enum class CapriTaskType {
    USER_INTERACTION,
    BACKGROUND_RESEARCH,
    PROJECT_PREPARATION,
    MAINTENANCE
}

data class CapriTaskRequest(
    val type: CapriTaskType,
    val importance: Int = 0,
    val canPause: Boolean = true
)

data class CapriCoreDecision(
    val handleIncomingTask: Boolean,
    val pauseBackgroundTask: Boolean,
    val explanation: String,
    val pauseApplied: Boolean = false
)

data class CapriConversationResult(
    val messageId: String,
    val reasoning: CapriAnalysis,
    val observation: ConversationObservation?,
    val contextEntry: CapriContextEntry?,
    val expression: CapriExpressionState
)

/**
 * UNA SOLA RESPUESTA por turno de conversación.
 *
 * Contiene la voz de la personalidad (texto + estado de ánimo)
 * y la expresión visual ya reconciliada por el núcleo, de modo
 * que nunca existen dos respuestas independientes que puedan
 * contradecirse.
 */
data class CapriTurn(
    val messageId: String,
    val replyText: String,
    val mood: CapriMood,
    val expression: CapriExpressionState,
    val reasoning: CapriAnalysis,
    val observation: ConversationObservation?,
    val contextEntry: CapriContextEntry?,
    /**
     * Origen real del texto de la respuesta.
     * Un fallback local jamás se etiqueta como AI_ENGINE.
     */
    val origin: CapriReplyOrigin = CapriReplyOrigin.LOCAL_ENGINE,
    /**
     * REGISTRO PENDIENTE de la respuesta (Etapa 6.4, A″). Cuando la
     * generación corre con guardia de commit, la respuesta NO se
     * registra en el contexto hasta que el turno se PUBLICA
     * ([CapriCore.commitReplyContext] lo consume). Un turno descartado
     * jamás confirma: su respuesta nunca entra en el contexto-
     * historial. Solo el núcleo lo asigna.
     */
    var pendingReplyContext: CapriContextEntry? = null
)

/**
 * GUARDIA DE COMMIT DE RESPUESTA (Etapa 6.4, H5).
 *
 * Serializa la validación de vigencia del turno y el registro de la
 * respuesta en el contexto temporal ([CapriCore.generateReply])
 * frente a la invalidación del turno (`supersedePending` de la
 * ViewModel), que incrementa la generación sobre el MISMO [lock].
 * Garantía de orden (operación atómica, sin I/O en la sección):
 *
 *  - si la invalidación del turno gana, la respuesta NO se registra
 *    (el commit se rechaza con [CancellationException]);
 *  - si el registro gana, queda ordenado ANTES de la invalidación
 *    del turno (la respuesta se comprometió con el turno vigente).
 *
 * Sin guardia (usos directos del núcleo), el registro se produce
 * sin comprobación de vigencia, como hasta ahora.
 */
class ReplyCommitGuard(
    /** Monitor compartido con la invalidación del turno. */
    val lock: Any,
    /** ¿El turno que solicita el commit sigue siendo el vigente? */
    val isTurnCurrent: () -> Boolean
)

class CapriCore(
    /**
     * Motor de inteligencia externo opcional.
     * DESACTIVADO por defecto (null): la conexión real se
     * inyectará en una etapa posterior (futuro Grok vía Worker).
     */
    private val aiClient: CapriAiClient? = null
) {

    /**
     * Costura de PRUEBA (solo tests): justo ANTES del commit de la
     * respuesta (fuera de la sección crítica). Reproduce la ventana
     * en la que una cancelación puede llegar antes del commit.
     * Nunca se asigna en producción.
     */
    internal var testHookBeforeReplyCommit: (() -> Unit)? = null

    /**
     * Costura de PRUEBA (solo tests): DENTRO de la sección crítica
     * del commit, con el monitor de la guardia ya retenido y la
     * vigencia ya validada. Reproduce el orden "el registro gana".
     * Nunca se asigna en producción.
     */
    internal var testHookDuringReplyCommit: (() -> Unit)? = null

    // IDENTIDAD

    fun getIdentity(): String =
        CapriIdentity.NATURE

    fun getProtectedPrinciples(): List<String> =
        CapriIdentity.protectedPrinciples.toList()

    fun getIdentityRule(): String =
        CapriIdentity.CORE_RULE

    // VALORES Y SEGURIDAD

    fun authorizeAction(
        permissionGranted: Boolean,
        involvesPrivateData: Boolean,
        userAuthorized: Boolean
    ): Boolean =
        CapriValues.canPerformAction(
            permissionGranted,
            involvesPrivateData,
            userAuthorized
        )

    // PERSONALIDAD

    fun getPersonalityTraits(): List<String> =
        CapriPersonality.coreTraits.toList()

    fun getCommunicationStyle(): List<String> =
        CapriPersonality.communicationStyle.toList()

    fun getPersonalityRule(): String =
        CapriPersonality.PERSONALITY_RULE

    // RAZONAMIENTO

    fun analyzeMessage(message: String): CapriAnalysis =
        CapriReasoning.analyze(message)

    // INTELIGENCIA CONVERSACIONAL

    fun analyzeConversationMessage(
        message: String
    ): ConversationObservation? =
        CapriConversationalIntelligence.analyzeMessage(message)

    /**
     * Recibe y analiza un mensaje.
     *
     * 1. Analiza la intención.
     * 2. Busca posibles observaciones.
     * 3. Registra el mensaje en el contexto temporal.
     *
     * No genera aprendizajes ni experiencias automáticamente.
     */

    fun processIncomingMessage(
        message: String,
        messageId: String = UUID.randomUUID().toString(),
        importance: Int = 5
    ): CapriConversationResult? {

        if (message.isBlank() || messageId.isBlank()) {
            return null
        }

        val reasoning = CapriReasoning.analyze(message)

        val observation =
            CapriConversationalIntelligence.analyzeMessage(message)

        val contextEntry = CapriContextManager.register(
            id = messageId,
            content = message,
            type = ContextType.USER_MESSAGE,
            importance = importance
        )

        return CapriConversationResult(
            messageId = messageId,
            reasoning = reasoning,
            observation = observation,
            contextEntry = contextEntry,
            expression = selectExpression(message, reasoning)
        )
    }

    /**
     * CORE decide la expresión visual a partir del contexto
     * y de la intención detectada. No depende de respuestas
     * locales antiguas ni de la respuesta del servidor.
     */
    private fun selectExpression(
        message: String,
        reasoning: CapriAnalysis
    ): CapriExpressionState {
        val text = message.trim().lowercase()
            .replace("á", "a")
            .replace("é", "e")
            .replace("í", "i")
            .replace("ó", "o")
            .replace("ú", "u")

        return when {
            text.isBlank() ->
                CapriExpressionState.NORMAL

            listOf(
                "sorprendeme", "no puede ser", "increible",
                "wow", "enserio", "de verdad?"
            ).any { text.contains(it) } ->
                CapriExpressionState.SURPRISED

            listOf(
                "hola", "buenas", "gracias", "genial",
                "perfecto", "excelente", "jaj", "listo"
            ).any { text.contains(it) } ->
                CapriExpressionState.HAPPY

            listOf(
                "estoy triste", "me siento mal", "estoy frustrado",
                "estoy frustrada", "me preocupa", "tengo miedo",
                "estoy cansado", "estoy cansada", "no funciona",
                "fallo", "error", "me molesta"
            ).any { text.contains(it) } ->
                CapriExpressionState.THINKING

            reasoning.intent == com.capri.assistant.reasoning.CapriIntent.RESEARCH ->
                CapriExpressionState.THINKING

            reasoning.intent == com.capri.assistant.reasoning.CapriIntent.CREATIVE_TASK ->
                CapriExpressionState.CURIOUS

            reasoning.intent == com.capri.assistant.reasoning.CapriIntent.QUESTION ->
                CapriExpressionState.CURIOUS

            text.contains("capri") || text.contains("ayudame") ->
                CapriExpressionState.CURIOUS

            else ->
                CapriExpressionState.NORMAL
        }
    }

    /**
     * FLUJO ÚNICO DE RESPUESTA.
     *
     * Procesa un mensaje de extremo a extremo:
     * 1. El núcleo analiza (razonamiento, observación, contexto)
     *    y propone la expresión visual.
     * 2. La personalidad de CAPRI genera su respuesta local
     *    (ánimo + texto de respaldo con su voz).
     * 3. Si hay un motor de inteligencia inyectado, su texto
     *    sustituye al local; ante cualquier fallo se usa el
     *    respaldo local, etiquetado con su origen real.
     * 4. El núcleo reconcilia la expresión final: el estado de
     *    ánimo de la personalidad manda cuando es emocional; si es
     *    NORMAL, decide el análisis. Ánimo, expresión, seguridad
     *    y acciones SIEMPRE son decisiones locales.
     *
     * Devuelve UNA sola respuesta ([CapriTurn]): no existen dos
     * generaciones independientes que puedan contradecirse.
     * No aprende ni confirma nada automáticamente.
     */
    fun generateReply(
        message: String,
        messageId: String = UUID.randomUUID().toString(),
        commitGuard: ReplyCommitGuard? = null
    ): CapriTurn? {

        val result =
            processIncomingMessage(message, messageId) ?: return null

        // La voz de la personalidad (rasgos y estilo propios de CAPRI):
        // fuente del ánimo y del texto de respaldo local.
        val reply = CapriVoice.respond(message)

        // Expresión final reconciliada por el núcleo (control local).
        val finalExpression =
            reconcileExpression(result.expression, reply.mood)

        // Motor de inteligencia externo (desactivado si no hay
        // cliente inyectado). Fallback honesto: sin texto externo
        // válido, la respuesta es local y así se etiqueta.
        val aiText = requestAiText(message, result)

        val replyText = aiText ?: reply.text

        // H5 (A″): el registro de la respuesta en el contexto temporal
        // es TRANSACCIONAL con su publicación. Sin guardia (usos
        // directos del núcleo) el registro es inmediato, como siempre.
        // Con guardia, la respuesta queda PENDIENTE: no se registra
        // aquí; [commitReplyContext] la incorpora al contexto SOLO si
        // el turno se publica, dentro de la misma sección crítica en la
        // que supersedePending() invalida el turno. Así una respuesta
        // descartada por STOP u obsolescencia jamás contamina el
        // contexto-historial. Solo estado en memoria: sin I/O.
        testHookBeforeReplyCommit?.invoke()
        val entradaPendiente = CapriContextEntry(
            id = UUID.randomUUID().toString(),
            content = replyText,
            type = ContextType.CAPRI_RESPONSE,
            importance = 4
        )
        val guardia = commitGuard
        val pendiente: CapriContextEntry? = if (guardia == null) {
            registerContext(
                id = entradaPendiente.id,
                content = entradaPendiente.content,
                type = entradaPendiente.type,
                importance = entradaPendiente.importance
            )
            null
        } else {
            synchronized(guardia.lock) {
                if (!guardia.isTurnCurrent()) {
                    throw CancellationException("Turno obsoleto: respuesta no registrada")
                }
                testHookDuringReplyCommit?.invoke()
            }
            entradaPendiente
        }

        return CapriTurn(
            messageId = result.messageId,
            replyText = replyText,
            mood = reply.mood,
            expression = finalExpression,
            reasoning = result.reasoning,
            observation = result.observation,
            contextEntry = result.contextEntry,
            origin = if (aiText != null) {
                CapriReplyOrigin.AI_ENGINE
            } else {
                CapriReplyOrigin.LOCAL_ENGINE
            },
            pendingReplyContext = pendiente
        )
    }

    /**
     * Consulta al motor de inteligencia externo, si está inyectado.
     *
     * DESACTIVADO por defecto: sin cliente, siempre devuelve null
     * y la respuesta se genera con el motor local de Capri.
     *
     * Cualquier fallo — timeout, red, HTTP, respuesta inválida,
     * texto vacío, texto por encima de [MAX_REPLY_LENGTH] o
     * excepción del cliente — cae al respaldo local, que NUNCA se
     * etiqueta como respuesta del motor externo.
     *
     * La cancelación de una operación asíncrona ([CancellationException])
     * NO se absorbe ni se convierte en fallback: se propaga al
     * llamador.
     */
    private fun requestAiText(
        message: String,
        result: CapriConversationResult
    ): String? {

        val client = aiClient ?: return null

        return try {
            val aiResult = client.ask(
                AiRequest(
                    message = message,
                    history = buildAiHistory(result),
                    context = buildAssistantContext(result)
                )
            )

            when (aiResult) {
                is AiResult.Success -> {
                    val text = aiResult.text

                    if (text.length > MAX_REPLY_LENGTH) {
                        // Una respuesta excesivamente grande es
                        // inválida: se trata como InvalidResponse
                        // y se usa el fallback local. Nunca llega
                        // al chat.
                        null
                    } else {
                        text.trim().takeIf { it.isNotBlank() }
                    }
                }

                is AiResult.Timeout,
                is AiResult.NetworkError,
                is AiResult.HttpError,
                is AiResult.InvalidResponse ->
                    null
            }
        } catch (e: CancellationException) {
            // La cancelación nunca se absorbe: se propaga.
            throw e
        } catch (e: Exception) {
            // Un cliente defectuoso nunca rompe la conversación.
            null
        }
    }

    /**
     * Historial VOLÁTIL del diálogo de la sesión actual, para dar
     * continuidad a la petición al motor de inteligencia.
     *
     * Solo incluye turnos del diálogo (usuario y respuestas de
     * Capri), en orden cronológico, limitado a [MAX_HISTORY_TURNS]
     * turnos y [MAX_TURN_LENGTH] caracteres por turno. Excluye el
     * mensaje actual (viaja por separado en `AiRequest.message`),
     * las notas internas de Capri y cualquier dato de sesiones
     * anteriores. No hay memoria permanente.
     */
    private fun buildAiHistory(
        result: CapriConversationResult
    ): List<AiTurn> {

        val currentEntryId = result.contextEntry?.id

        return getContext()
            .filter {
                it.id != currentEntryId &&
                    (
                        it.type == ContextType.USER_MESSAGE ||
                            it.type == ContextType.CAPRI_RESPONSE
                        )
            }
            .takeLast(MAX_HISTORY_TURNS)
            .map {
                AiTurn(
                    author = if (it.type == ContextType.USER_MESSAGE) {
                        AiTurnAuthor.USER
                    } else {
                        AiTurnAuthor.CAPRI
                    },
                    text = it.content.take(MAX_TURN_LENGTH)
                )
            }
    }

    /**
     * Único árbitro de la expresión visual.
     *
     * Un estado de ánimo emocional de la personalidad es la señal
     * más fuerte de la reacción de CAPRI y prevalece sobre el
     * análisis; con ánimo NORMAL decide el análisis. Así la burbuja
     * y el avatar nunca se contradicen.
     */
    private fun reconcileExpression(
        analysisExpression: CapriExpressionState,
        mood: CapriMood
    ): CapriExpressionState = when (mood) {

        CapriMood.HAPPY ->
            CapriExpressionState.HAPPY

        CapriMood.ANGRY ->
            CapriExpressionState.ANGRY

        CapriMood.SURPRISED ->
            CapriExpressionState.SURPRISED

        CapriMood.THINKING ->
            CapriExpressionState.THINKING

        CapriMood.CURIOUS ->
            CapriExpressionState.CURIOUS

        // Sin emoción declarada: decide el análisis del núcleo.
        CapriMood.NORMAL ->
            analysisExpression
    }

    /**
     * Registra una observación conversacional únicamente
     * cuando existe confirmación explícita del usuario.
     *
     * La confianza del análisis no equivale a confirmación.
     */

    fun registerConfirmedObservation(
    id: String,
    evidenceId: String,
    observation: ConversationObservation,
    userConfirmed: Boolean = false,
    containsPrivateData: Boolean = false,
    authorized: Boolean = false
): CapriLearningEntry? {

    if (!userConfirmed) {
        return null
    }

    return CapriConversationalIntelligence.registerConfirmedObservation(
        id = id,
        evidenceId = evidenceId,
        observation = observation,
        containsPrivateData = containsPrivateData,
        authorized = authorized,
        userConfirmed = userConfirmed
    )
    }

    fun getConversationalLearnings(): List<CapriLearningEntry> =
        CapriConversationalIntelligence.getAllLearnings()

    fun getUserLearnings(): List<CapriLearningEntry> =
        CapriConversationalIntelligence.getUserLearnings()

    fun getCapriLearnings(): List<CapriLearningEntry> =
        CapriConversationalIntelligence.getCapriLearnings()

    fun rejectConversationalLearning(id: String): Boolean =
        CapriConversationalIntelligence.rejectLearning(id)

    fun getConversationalLearningCount(): Int =
        CapriConversationalIntelligence.getLearningCount()

    // CONTEXTO TEMPORAL

    fun registerContext(
        id: String,
        content: String,
        type: ContextType,
        importance: Int = 5
    ): CapriContextEntry? =
        CapriContextManager.register(
            id,
            content,
            type,
            importance
        )

    /**
     * CONFIRMA el registro pendiente de una respuesta (Etapa 6.4, A″):
     * la incorpora al contexto temporal. SOLO la publicación del turno
     * debe llamarlo, dentro de la misma sección crítica que decide
     * publicar. Un turno descartado nunca confirma: su respuesta jamás
     * entra en el contexto-historial. Operación en memoria: sin I/O.
     */
    fun commitReplyContext(turn: CapriTurn) {
        val pendiente = turn.pendingReplyContext ?: return
        turn.pendingReplyContext = null
        registerContext(
            id = pendiente.id,
            content = pendiente.content,
            type = pendiente.type,
            importance = pendiente.importance
        )
    }

    fun getContext(): List<CapriContextEntry> =
        CapriContextManager.getAll()

    fun getRecentContext(
        limit: Int = 10
    ): List<CapriContextEntry> =
        CapriContextManager.getRecent(limit)

    fun getContextByType(
        type: ContextType
    ): List<CapriContextEntry> =
        CapriContextManager.getByType(type)

    fun getImportantContext(
        minimumImportance: Int = 7
    ): List<CapriContextEntry> =
        CapriContextManager.getImportant(minimumImportance)

    fun getContextCount(): Int =
        CapriContextManager.getEntryCount()

    fun getMaximumContextEntries(): Int =
        CapriContextManager.getMaximumEntries()

    fun clearSessionContext() {
        CapriContextManager.clear()
    }

    // EXPRESIONES

    @androidx.annotation.DrawableRes
    fun getExpressionImage(
        state: CapriExpressionState
    ): Int =
        CapriExpression.imageFor(state)

    fun getAvailableExpressions(): List<CapriExpressionState> =
        CapriExpressionState.values().toList()

    // INTERESES

    fun getInitialInterests(): List<CapriInterest> =
        CapriInterests.getInitialInterests()

    fun getAllInterests(): List<CapriInterest> =
        CapriInterests.getAllInterests()

    fun getActiveInterests(): List<CapriInterest> =
        CapriInterests.getActiveInterests()

    fun getInterest(name: String): CapriInterest? =
        CapriInterests.getInterest(name)

    fun registerInterestEvidence(
        name: String,
        description: String,
        evidenceId: String,
        source: InterestSource
    ): CapriInterest? =
        CapriInterests.registerEvidence(
            name,
            description,
            evidenceId,
            source
        )

    fun retireInterest(name: String): Boolean =
        CapriInterests.retireInterest(name)

    fun restoreInterest(name: String): Boolean =
        CapriInterests.restoreInterest(name)

    fun getInterestCount(): Int =
        CapriInterests.getInterestCount()

    fun getActiveInterestCount(): Int =
        CapriInterests.getActiveInterestCount()

    // INICIATIVA

    fun createProposal(
        title: String,
        reason: String,
        importance: Int
    ): CapriProposal? =
        CapriInitiative.createProposal(
            title,
            reason,
            importance
        )

    fun shouldSuggestProposal(
        proposal: CapriProposal,
        userIsBusy: Boolean
    ): Boolean =
        CapriInitiative.shouldSuggest(
            proposal,
            userIsBusy
        )

    fun getProposals(): List<CapriProposal> =
        CapriInitiative.getAllProposals()

    fun getPendingProposals(): List<CapriProposal> =
        CapriInitiative.getPendingProposals()

    fun getProposal(id: String): CapriProposal? =
        CapriInitiative.getProposal(id)

    fun acceptProposal(id: String) =
        CapriInitiative.acceptProposal(id)

    fun rejectProposal(id: String) =
        CapriInitiative.rejectProposal(id)

    fun removeProposal(id: String): Boolean =
        CapriInitiative.removeProposal(id)

    fun getProposalCount(): Int =
        CapriInitiative.getProposalCount()

    // ACTIVIDADES

    fun createActivityTask(
        id: String,
        description: String,
        importance: Int = 5,
        canPause: Boolean = true
    ): CapriActivityTask? =
        CapriActivity.createTask(
            id,
            description,
            importance,
            canPause
        )

    /**
     * Actualiza el estado de una tarea por identificador.
     * Solo se modifica el estado: el resto de los datos
     * de la tarea se conservan intactos.
     */
    fun updateActivityTask(
        id: String,
        newStatus: CapriTaskStatus
    ): CapriActivityTask? =
        CapriActivity.updateStatus(
            id,
            newStatus
        )

    fun startActivityTask(id: String) =
        CapriActivity.startTask(id)

    fun pauseActivityTask(id: String) =
        CapriActivity.pauseTask(id)

    fun completeActivityTask(id: String) =
        CapriActivity.completeTask(id)

    fun failActivityTask(id: String) =
        CapriActivity.failTask(id)

    /**
     * STOP: cancela una tarea que todavía no se ha ejecutado
     * (PENDIENTE o PAUSA). Las tareas en ejecución deben
     * pausarse primero; nunca se cancelan en caliente.
     */
    fun cancelActivityTask(id: String): CapriActivityTask? =
        CapriActivity.cancelTask(id)

    /**
     * STOP: cancela todas las acciones pendientes que todavía
     * no se hayan ejecutado. Devuelve el número de canceladas.
     */
    fun stopPendingActions(): Int =
        CapriActivity.stopPendingTasks()

    fun getActivityTask(id: String): CapriActivityTask? =
        CapriActivity.getTask(id)

    fun getAllActivityTasks(): List<CapriActivityTask> =
        CapriActivity.getAllTasks()

    fun getPendingActivityTasks(): List<CapriActivityTask> =
        CapriActivity.getPendingTasks()

    fun getRunningActivityTasks(): List<CapriActivityTask> =
        CapriActivity.getRunningTasks()

    fun getPausedActivityTasks(): List<CapriActivityTask> =
        CapriActivity.getPausedTasks()

    fun isActivityBusy(): Boolean =
        CapriActivity.isBusy()

    fun getActivityTaskCount(): Int =
        CapriActivity.getTaskCount()

    fun getAvailableTaskStatuses(): List<CapriTaskStatus> =
        CapriTaskStatus.values().toList()

    // EXPERIENCIAS

    /**
     * Registra una experiencia como NO confirmada.
     *
     * La confirmación es una acción explícita y verificable
     * del usuario: debe realizarse mediante [confirmExperience].
     * Un parámetro programático nunca equivale a consentimiento.
     */
    fun registerExperience(
        id: String,
        description: String,
        type: ExperienceType,
        importance: Int = 5
    ): CapriExperienceEntry? =
        CapriExperience.register(
            id,
            description,
            type,
            importance
        )

    fun getExperiences(): List<CapriExperienceEntry> =
        CapriExperience.getAll()

    fun getExperience(id: String): CapriExperienceEntry? =
        CapriExperience.getById(id)

    fun getExperiencesByType(
        type: ExperienceType
    ): List<CapriExperienceEntry> =
        CapriExperience.getByType(type)

    fun getRecentExperiences(
        limit: Int = 10
    ): List<CapriExperienceEntry> =
        CapriExperience.getRecent(limit)

    fun getImportantExperiences(
        minimumImportance: Int = 7
    ): List<CapriExperienceEntry> =
        CapriExperience.getImportant(minimumImportance)

    fun getUnconfirmedExperiences(): List<CapriExperienceEntry> =
        CapriExperience.getUnconfirmed()

    fun confirmExperience(id: String) =
        CapriExperience.confirm(id)

    fun removeExperience(id: String): Boolean =
        CapriExperience.remove(id)

    fun getExperienceCount(): Int =
        CapriExperience.getExperienceCount()

    /**
     * Contexto OPERATIVO SEGURO que acompaña cada petición al
     * modelo: identidad protegida, principios, personalidad,
     * estilo, límites, intención y expresión.
     *
     * PRIVACIDAD: NO incluye datos personales (intereses,
     * experiencias ni aprendizajes). El consentimiento para el
     * aprendizaje local NO habilita el envío de esos datos a
     * Cloudflare ni a Grok: permanecen en el dispositivo. La
     * interfaz de consentimiento externo de la Etapa 5
     * ([com.capri.assistant.ai.ConsentGatedClient] /
     * [com.capri.assistant.ai.EXTERNAL_CONSENT_NOTICE]) autoriza
     * ÚNICAMENTE el envío del mensaje y del historial al motor
     * externo; la autorización explícita para transmitir datos
     * personales sigue pendiente de una etapa posterior (M-3).
     * No crea recuerdos ni aprende automáticamente.
     */
    fun buildAssistantContext(
        result: CapriConversationResult
    ): String = buildString {
        appendLine("IDENTIDAD: ${getIdentity()}")
        appendLine("PRINCIPIOS PROTEGIDOS: ${getProtectedPrinciples().joinToString("; ")}")
        appendLine("RASGOS: ${getPersonalityTraits().joinToString("; ")}")
        appendLine("ESTILO: ${getCommunicationStyle().joinToString("; ")}")
        appendLine("REGLA DE PERSONALIDAD: ${getPersonalityRule()}")
        appendLine("INTENCIÓN DETECTADA: ${result.reasoning.intent.name}")
        appendLine("EXPRESIÓN VISUAL: ${result.expression.name}")
        appendLine(
            "LÍMITES: no afirmes tener conciencia humana, " +
                "no inventes recuerdos ni experiencias y distingue hechos de hipótesis."
        )
    }

    /**
     * Contexto PERSONAL del usuario: intereses, experiencias
     * confirmadas y aprendizajes.
     *
     * PRIVACIDAD: este bloque NUNCA se envía al motor externo
     * (no forma parte de `AiRequest.context`). Se mantiene
     * separado y disponible solo en el dispositivo para una
     * futura etapa de consentimiento externo. Que el usuario
     * haya confirmado un aprendizaje local no significa que
     * autorice enviarlo a Cloudflare o a Grok.
     */
    fun buildPersonalContext(): String = buildString {
        val interests = getActiveInterests().take(5)
        if (interests.isNotEmpty()) {
            appendLine(
                "INTERESES ACTIVOS: " +
                    interests.joinToString("; ") { "${it.name}: ${it.description}" }
            )
        }

        val confirmedExperiences = getExperiences()
            .filter { it.confirmed }
            .takeLast(3)
        if (confirmedExperiences.isNotEmpty()) {
            appendLine(
                "EXPERIENCIAS CONFIRMADAS: " +
                    confirmedExperiences.joinToString("; ") { it.description }
            )
        }

        // Una hipótesis nunca se presenta como hecho confirmado:
        // cada aprendizaje se etiqueta con su nivel de evidencia.
        val userLearnings = getUserLearnings()
            .filter { it.status != LearningStatus.REJECTED }
            .take(5)
        if (userLearnings.isNotEmpty()) {
            appendLine(
                "APRENDIZAJES DEL USUARIO " +
                    "(nivel de evidencia entre corchetes; " +
                    "una hipótesis no es un hecho confirmado): " +
                    userLearnings.joinToString("; ") {
                        "[${it.status}] ${it.observation}"
                    }
            )
        }
    }

    // APRENDIZAJE DIRECTO CONTROLADO

    fun registerLearningObservation(
        id: String,
        evidenceId: String,
        subject: LearningSubject,
        observation: String,
        userConfirmed: Boolean,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {
        // El análisis nunca equivale a consentimiento.
        // Esta función solo debe llamarse después de una
        // confirmación explícita en la interfaz.
        if (!userConfirmed) return null

        return CapriLearning.observe(
            id = id,
            evidenceId = evidenceId,
            subject = subject,
            observation = observation,
            containsPrivateData = containsPrivateData,
            authorized = authorized
        )
    }

    fun getLearnings(): List<CapriLearningEntry> =
        CapriLearning.getAll()

    fun getLearningsBySubject(
        subject: LearningSubject
    ): List<CapriLearningEntry> =
        CapriLearning.getBySubject(subject)

    fun getLearningsByStatus(
        status: LearningStatus
    ): List<CapriLearningEntry> =
        CapriLearning.getByStatus(status)

    fun getLearningsBySubjectAndStatus(
        subject: LearningSubject,
        status: LearningStatus
    ): List<CapriLearningEntry> =
        CapriLearning.getBySubjectAndStatus(subject, status)

    fun correctLearning(
        id: String,
        subject: LearningSubject,
        correctedObservation: String,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? =
        CapriLearning.correct(
            id,
            subject,
            correctedObservation,
            containsPrivateData,
            authorized
        )

    fun rejectLearning(id: String): Boolean =
        CapriLearning.reject(id)

    fun rejectLearning(
        id: String,
        subject: LearningSubject
    ): Boolean =
        CapriLearning.reject(id, subject)

    fun getLearningCount(): Int =
        CapriLearning.getAll().size

    // COORDINACIÓN DE TAREAS

    private fun calculatePriority(
        task: CapriTaskRequest
    ): Int {

        val importance = task.importance.coerceIn(0, 10)

        val basePriority = when (task.type) {
            CapriTaskType.USER_INTERACTION -> 100
            CapriTaskType.BACKGROUND_RESEARCH -> 50
            CapriTaskType.PROJECT_PREPARATION -> 40
            CapriTaskType.MAINTENANCE -> 30
        }

        return basePriority + importance
    }

    /**
     * Evalúa prioridades.
     *
     * Es una decisión informativa:
     * no cambia el estado de ninguna actividad.
     */

    fun coordinate(
        incoming: CapriTaskRequest,
        background: CapriTaskRequest?
    ): CapriCoreDecision {

        if (background == null) {
            return CapriCoreDecision(
                true,
                false,
                "No hay tareas secundarias que coordinar."
            )
        }

        val incomingPriority = calculatePriority(incoming)
        val backgroundPriority = calculatePriority(background)

        val shouldPause =
            background.type != CapriTaskType.USER_INTERACTION &&
            background.canPause &&
            incomingPriority > backgroundPriority

        val explanation = when {
            shouldPause ->
                "La tarea entrante tiene mayor prioridad. Se recomienda pausar la tarea secundaria."

            incomingPriority > backgroundPriority &&
                !background.canPause ->
                "La tarea secundaria no puede pausarse."

            else ->
                "Las prioridades permiten que la tarea secundaria continúe."
        }

        return CapriCoreDecision(
            handleIncomingTask = true,
            pauseBackgroundTask = shouldPause,
            explanation = explanation
        )
    }

    /**
     * Evalúa y solicita la pausa de una actividad existente.
     *
     * Comprueba después si la actividad realmente quedó pausada.
     * No ejecuta ni cancela el trabajo externo de esa actividad.
     */

    fun coordinateAndApply(
        incoming: CapriTaskRequest,
        background: CapriTaskRequest?,
        backgroundTaskId: String
    ): CapriCoreDecision {

        val decision = coordinate(incoming, background)

        if (!decision.pauseBackgroundTask) {
            return decision
        }

        if (backgroundTaskId.isBlank()) {
            return decision.copy(
                explanation = "No se proporcionó un identificador válido para la tarea secundaria."
            )
        }

        val existingTask = CapriActivity.getTask(backgroundTaskId)

        if (existingTask == null) {
            return decision.copy(
                explanation = "La tarea que se quería pausar no existe."
            )
        }

        CapriActivity.pauseTask(backgroundTaskId)

        val paused =
            CapriActivity.getTask(backgroundTaskId)?.status ==
                CapriTaskStatus.PAUSED

        return decision.copy(
            pauseApplied = paused,
            explanation = if (paused) {
                "La prioridad entrante es mayor y la tarea secundaria quedó pausada."
            } else {
                "Se solicitó la pausa, pero la actividad no confirmó el estado pausado."
            }
        )
    }
}
