
package com.capri.assistant.conversation

import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.CapriLearningEntry
import com.capri.assistant.learning.LearningSubject

/**
 * CAPRI CONVERSATIONAL INTELLIGENCE 2.0
 *
 * Coordina comprensión conversacional y aprendizaje.
 * No convierte automáticamente cada mensaje en aprendizaje.
 */

object CapriConversationalIntelligence {

    // COMPRENSIÓN

    fun analyzeMessage(
        message: String
    ): ConversationObservation? {
        return CapriConversationAnalysis.analyze(message)
    }

    // APRENDIZAJE CONTROLADO

    fun registerConfirmedObservation(
        id: String,
        evidenceId: String,
        observation: ConversationObservation,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        // Rechazar observaciones inciertas.

        if (observation.context != ConversationContext.DIRECT) {
            return null
        }

        // Exigir un nivel mínimo de confianza.

        if (observation.confidence < 60) {
            return null
        }

        // No registrar señales vacías.

        if (observation.signal == ConversationSignal.NONE) {
            return null
        }

        return CapriLearning.observe(
            id = id,
            evidenceId = evidenceId,
            subject = LearningSubject.USER,
            observation = observation.evidence,
            containsPrivateData = containsPrivateData,
            authorized = authorized
        )
    }

    // CONSULTA DE APRENDIZAJES

    fun getAllLearnings(): List<CapriLearningEntry> =
        CapriLearning.getAll()

    fun getUserLearnings(): List<CapriLearningEntry> =
        CapriLearning.getBySubject(LearningSubject.USER)

    fun getCapriLearnings(): List<CapriLearningEntry> =
        CapriLearning.getBySubject(LearningSubject.CAPRI)

    // CORRECCIÓN

    fun rejectLearning(id: String): Boolean =
        CapriLearning.reject(id)

    // ESTADO

    fun getLearningCount(): Int =
        CapriLearning.getAll().size
}
