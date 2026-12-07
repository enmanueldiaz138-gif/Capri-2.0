
package com.capri.assistant.core

import com.capri.assistant.values.CapriValues
import com.capri.assistant.personality.CapriPersonality
import com.capri.assistant.reasoning.CapriReasoning
import com.capri.assistant.reasoning.CapriAnalysis
import com.capri.assistant.expression.CapriExpression
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.interests.CapriInterest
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
import com.capri.assistant.conversation.CapriConversationAnalysis
import com.capri.assistant.conversation.ConversationObservation

/**
 * CAPRI CORE
 * Núcleo coordinador de CAPRI 2.0.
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
    val explanation: String
)

class CapriCore {

    // IDENTIDAD

    fun getIdentity(): String = CapriIdentity.NATURE

    fun getProtectedPrinciples(): List<String> =
        CapriIdentity.protectedPrinciples.toList()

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

    // ANÁLISIS DE CONVERSACIÓN

    fun analyzeConversationMessage(
        message: String
    ): ConversationObservation? =
        CapriConversationAnalysis.analyze(message)

    // EXPRESIONES

    fun getExpressionImage(
        state: CapriExpressionState
    ): String =
        CapriExpression.imageFor(state)

    fun getAvailableExpressions(): List<CapriExpressionState> =
        CapriExpressionState.values().toList()

    // INTERESES

    fun getInitialInterests(): List<CapriInterest> =
        CapriInterests.getInitialInterests()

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

    // ACTIVIDAD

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

    fun updateActivityTask(
        task: CapriActivityTask,
        newStatus: CapriTaskStatus
    ): CapriActivityTask =
        CapriActivity.updateStatus(
            task,
            newStatus
        )

    fun getAvailableTaskStatuses(): List<CapriTaskStatus> =
        CapriTaskStatus.values().toList()

    // EXPERIENCIAS

    fun registerExperience(
        id: String,
        description: String,
        type: ExperienceType,
        importance: Int = 5,
        confirmed: Boolean = false
    ): CapriExperienceEntry? =
        CapriExperience.register(
            id,
            description,
            type,
            importance,
            confirmed
        )

    fun getExperiences(): List<CapriExperienceEntry> =
        CapriExperience.getAll()

    fun getExperiencesByType(
        type: ExperienceType
    ): List<CapriExperienceEntry> =
        CapriExperience.getByType(type)

    fun getImportantExperiences(
        minimumImportance: Int = 7
    ): List<CapriExperienceEntry> =
        CapriExperience.getImportant(minimumImportance)

    // APRENDIZAJE

    fun registerLearningObservation(
        id: String,
        evidenceId: String,
        subject: LearningSubject,
        observation: String,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? =
        CapriLearning.observe(
            id,
            evidenceId,
            subject,
            observation,
            containsPrivateData,
            authorized
        )

    fun getLearnings(): List<CapriLearningEntry> =
        CapriLearning.getAll()

    fun getLearningsBySubject(
        subject: LearningSubject
    ): List<CapriLearningEntry> =
        CapriLearning.getBySubject(subject)

    fun rejectLearning(id: String): Boolean =
        CapriLearning.reject(id)

    // COORDINACIÓN DE TAREAS

    private fun calculatePriority(task: CapriTaskRequest): Int {
        val importance = task.importance.coerceIn(0, 10)

        val basePriority = when (task.type) {
            CapriTaskType.USER_INTERACTION -> 100
            CapriTaskType.BACKGROUND_RESEARCH -> 50
            CapriTaskType.PROJECT_PREPARATION -> 40
            CapriTaskType.MAINTENANCE -> 30
        }

        return basePriority + importance
    }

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
                "La tarea entrante tiene mayor prioridad. Se solicita pausar la tarea secundaria."

            incomingPriority > backgroundPriority &&
                !background.canPause ->
                "La tarea secundaria no puede pausarse automáticamente."

            else ->
                "Las prioridades permiten que la tarea secundaria continúe."
        }

        return CapriCoreDecision(
            true,
            shouldPause,
            explanation
        )
    }
}
