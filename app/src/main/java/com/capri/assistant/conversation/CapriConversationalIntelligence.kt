
package com.capri.assistant.conversation

import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.CapriLearningEntry
import com.capri.assistant.learning.LearningSubject
import com.capri.assistant.learning.LearningStatus

/**
 * CAPRI CONVERSATIONAL INTELLIGENCE 2.1
 *
 * Coordina análisis conversacional y aprendizaje controlado.
 *
 * Analizar un mensaje NO significa aprenderlo.
 * El registro requiere una llamada explícita.
 */

object CapriConversationalIntelligence {

    private const val MIN_CONFIDENCE = 60
    private const val MAX_CONFIDENCE = 100

    // --------------------------------------------------
    // COMPRENSIÓN
    // --------------------------------------------------

    fun analyzeMessage(
        message: String
    ): ConversationObservation? {
        return CapriConversationAnalysis.analyze(message)
    }

    // --------------------------------------------------
    // VALIDACIÓN
    // --------------------------------------------------

    /**
     * Comprueba si una observación puede proponerse
     * para el registro de aprendizaje.
     *
     * Esto no registra ningún aprendizaje.
     */
    fun canRegisterObservation(
        observation: ConversationObservation
    ): Boolean {

        if (observation.subject != "USER") {
            return false
        }

        if (observation.signal == ConversationSignal.NONE) {
            return false
        }

        if (observation.context != ConversationContext.DIRECT) {
            return false
        }

        if (observation.confidence !in MIN_CONFIDENCE..MAX_CONFIDENCE) {
            return false
        }

        if (observation.evidence.isBlank()) {
            return false
        }

        return true
    }

    // --------------------------------------------------
    // APRENDIZAJE CONTROLADO
    // --------------------------------------------------

    /**
     * Registra una observación únicamente cuando
     * se solicita explícitamente.
     *
     * Los datos privados requieren autorización.
     */
    fun registerConfirmedObservation(
        id: String,
        evidenceId: String,
        observation: ConversationObservation,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        if (id.isBlank() || evidenceId.isBlank()) {
            return null
        }

        if (!canRegisterObservation(observation)) {
            return null
        }

        if (containsPrivateData && !authorized) {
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

    // --------------------------------------------------
    // CONSULTA DE APRENDIZAJES
    // --------------------------------------------------

    fun getAllLearnings(): List<CapriLearningEntry> =
        CapriLearning.getAll()

    fun getUserLearnings(): List<CapriLearningEntry> =
        CapriLearning.getBySubject(LearningSubject.USER)

    fun getCapriLearnings(): List<CapriLearningEntry> =
        CapriLearning.getBySubject(LearningSubject.CAPRI)

    fun getLearningsByStatus(
        status: LearningStatus
    ): List<CapriLearningEntry> =
        CapriLearning.getByStatus(status)

    fun getLearningsBySubjectAndStatus(
        subject: LearningSubject,
        status: LearningStatus
    ): List<CapriLearningEntry> =
        CapriLearning.getBySubjectAndStatus(subject, status)

    // --------------------------------------------------
    // CORRECCIÓN Y RECHAZO
    // --------------------------------------------------

    fun correctUserLearning(
        id: String,
        correctedObservation: String,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        if (id.isBlank() || correctedObservation.isBlank()) {
            return null
        }

        if (containsPrivateData && !authorized) {
            return null
        }

        return CapriLearning.correct(
            id = id,
            subject = LearningSubject.USER,
            correctedObservation = correctedObservation,
            containsPrivateData = containsPrivateData,
            authorized = authorized
        )
    }

    fun rejectLearning(id: String): Boolean =
        CapriLearning.reject(id)

    fun rejectLearning(
        id: String,
        subject: LearningSubject
    ): Boolean =
        CapriLearning.reject(id, subject)

    // --------------------------------------------------
    // ESTADO
    // --------------------------------------------------

    fun getLearningCount(): Int =
        CapriLearning.getAll().size
}
