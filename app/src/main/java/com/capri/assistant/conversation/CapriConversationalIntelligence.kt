
package com.capri.assistant.conversation

import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.CapriLearningEntry
import com.capri.assistant.learning.LearningSubject

/**
 * CAPRI CONVERSATIONAL INTELLIGENCE
 *
 * Coordinador de comprensión conversacional y aprendizaje.
 *
 * El análisis y el aprendizaje se mantienen separados:
 * analizar un mensaje NO significa aprenderlo automáticamente.
 */

object CapriConversationalIntelligence {

    // COMPRENSIÓN

    fun analyzeMessage(
        message: String
    ): ConversationObservation? {
        return CapriConversationAnalysis.analyze(message)
    }

    // APRENDIZAJE CONFIRMADO

    fun registerConfirmedObservation(
        id: String,
        evidenceId: String,
        observation: ConversationObservation,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        if (observation.confidence < 60) {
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

    fun getAllLearnings(): List<CapriLearningEntry> {
        return CapriLearning.getAll()
    }

    fun getUserLearnings(): List<CapriLearningEntry> {
        return CapriLearning.getBySubject(
            LearningSubject.USER
        )
    }

    fun getCapriLearnings(): List<CapriLearningEntry> {
        return CapriLearning.getBySubject(
            LearningSubject.CAPRI
        )
    }

    // CORRECCIÓN

    fun rejectLearning(id: String): Boolean {
        return CapriLearning.reject(id)
    }

    // ESTADO

    fun getLearningCount(): Int {
        return CapriLearning.getAll().size
    }
}
