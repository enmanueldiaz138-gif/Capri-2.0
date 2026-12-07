
package com.capri.assistant.learning

/**
 * CAPRI LEARNING 2.1
 *
 * Gestiona aprendizajes temporales y sus evidencias.
 *
 * Mantiene separados los aprendizajes del usuario
 * y los aprendizajes propios de CAPRI.
 *
 * No implementa memoria permanente.
 */

enum class LearningSubject {
    USER,
    CAPRI
}

enum class LearningStatus {
    HYPOTHESIS,
    DEVELOPING,
    ESTABLISHED,
    REJECTED
}

data class CapriLearningEntry(
    val id: String,
    val subject: LearningSubject,
    val observation: String,
    val evidenceCount: Int,
    val status: LearningStatus
)

object CapriLearning {

    private val entries =
        mutableListOf<CapriLearningEntry>()

    private val evidenceIds =
        mutableMapOf<Pair<String, LearningSubject>, MutableSet<String>>()

    /**
     * Registra una nueva evidencia.
     *
     * Los identificadores evitan duplicaciones,
     * pero no garantizan que las evidencias sean independientes.
     */

    @Synchronized
    fun observe(
        id: String,
        evidenceId: String,
        subject: LearningSubject,
        observation: String,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        if (
            id.isBlank() ||
            evidenceId.isBlank() ||
            observation.isBlank()
        ) return null

        if (containsPrivateData && !authorized) {
            return null
        }

        val existing = entries.find {
            it.id == id && it.subject == subject
        }

        if (existing?.status == LearningStatus.REJECTED) {
            return null
        }

        val key = id to subject

        val registeredEvidence =
            evidenceIds.getOrPut(key) {
                mutableSetOf()
            }

        if (!registeredEvidence.add(evidenceId)) {
            return null
        }

        if (existing == null) {

            val entry = CapriLearningEntry(
                id = id,
                subject = subject,
                observation = observation,
                evidenceCount = 1,
                status = LearningStatus.HYPOTHESIS
            )

            entries.add(entry)
            return entry
        }

        val updatedCount = existing.evidenceCount + 1

        val updatedStatus = calculateStatus(updatedCount)

        val updated = existing.copy(
            evidenceCount = updatedCount,
            status = updatedStatus
        )

        val index = entries.indexOf(existing)

        if (index == -1) return null

        entries[index] = updated

        return updated
    }

    /**
     * Calcula el nivel de respaldo.
     *
     * ESTABLISHED no significa verdad absoluta.
     */

    private fun calculateStatus(
        evidenceCount: Int
    ): LearningStatus {

        return when {
            evidenceCount >= 5 ->
                LearningStatus.ESTABLISHED

            evidenceCount >= 3 ->
                LearningStatus.DEVELOPING

            else ->
                LearningStatus.HYPOTHESIS
        }
    }

    // CONSULTAS

    @Synchronized
    fun getAll(): List<CapriLearningEntry> =
        entries.toList()

    @Synchronized
    fun getBySubject(
        subject: LearningSubject
    ): List<CapriLearningEntry> =
        entries.filter { it.subject == subject }

    @Synchronized
    fun getByStatus(
        status: LearningStatus
    ): List<CapriLearningEntry> =
        entries.filter { it.status == status }

    @Synchronized
    fun getBySubjectAndStatus(
        subject: LearningSubject,
        status: LearningStatus
    ): List<CapriLearningEntry> =
        entries.filter {
            it.subject == subject &&
            it.status == status
        }

    @Synchronized
    fun getEvidenceCount(
        id: String,
        subject: LearningSubject
    ): Int {

        return evidenceIds[id to subject]?.size ?: 0
    }

    // CORRECCIÓN

    /**
     * Permite corregir una observación.
     *
     * La corrección no elimina el aprendizaje anterior:
     * actualiza su contenido y reinicia su nivel de respaldo.
     */

    @Synchronized
    fun correct(
        id: String,
        subject: LearningSubject,
        correctedObservation: String,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        if (
            id.isBlank() ||
            correctedObservation.isBlank()
        ) return null

        if (containsPrivateData && !authorized) {
            return null
        }

        val existing = entries.find {
            it.id == id && it.subject == subject
        } ?: return null

        if (existing.status == LearningStatus.REJECTED) {
            return null
        }

        val corrected = existing.copy(
            observation = correctedObservation,
            evidenceCount = 0,
            status = LearningStatus.HYPOTHESIS
        )

        val index = entries.indexOf(existing)

        if (index == -1) return null

        entries[index] = corrected

        evidenceIds.remove(id to subject)

        return corrected
    }

    // RECHAZO

    @Synchronized
    fun reject(id: String): Boolean {

        val matches = entries.filter {
            it.id == id
        }

        if (matches.size != 1) return false

        return rejectInternal(matches.first())
    }

    @Synchronized
    fun reject(
        id: String,
        subject: LearningSubject
    ): Boolean {

        val entry = entries.find {
            it.id == id && it.subject == subject
        } ?: return false

        return rejectInternal(entry)
    }

    private fun rejectInternal(
        entry: CapriLearningEntry
    ): Boolean {

        val index = entries.indexOf(entry)

        if (index == -1) return false

        if (entry.status == LearningStatus.REJECTED) {
            return false
        }

        entries[index] = entry.copy(
            status = LearningStatus.REJECTED
        )

        return true
    }

    // LIMPIEZA

    @Synchronized
    fun clearAll() {
        entries.clear()
        evidenceIds.clear()
    }
}
