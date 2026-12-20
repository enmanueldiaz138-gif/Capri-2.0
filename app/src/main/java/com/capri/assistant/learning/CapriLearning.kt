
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
 *
 * Almacenamiento limitado:
 * - Máximo [MAX_LEARNINGS] aprendizajes.
 * - Máximo [MAX_EVIDENCE_PER_LEARNING] evidencias por aprendizaje.
 * - Política de expulsión segura: nunca elimina aprendizajes
 *   establecidos ni reactiva entradas rechazadas.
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

    private const val MAX_LEARNINGS = 50
    private const val MAX_EVIDENCE_PER_LEARNING = 25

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

        // Una entrada rechazada nunca se reactiva.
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

            // Expulsión segura si el almacén está lleno.
            if (entries.size >= MAX_LEARNINGS && !evictOne()) {
                // Solo quedan aprendizajes establecidos:
                // no se elimina ninguno; se rechaza el alta.
                registeredEvidence.remove(evidenceId)
                return null
            }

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

        // Un aprendizaje saturado no acepta más evidencias.
        if (registeredEvidence.size > MAX_EVIDENCE_PER_LEARNING) {
            registeredEvidence.remove(evidenceId)
            return null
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

    /**
     * Expulsión segura para dejar sitio a un aprendizaje nuevo.
     *
     * Orden: rechazados → hipótesis con menos evidencia →
     * en desarrollo. Nunca elimina aprendizajes establecidos.
     */

    private fun evictOne(): Boolean {

        val rejected = entries.firstOrNull {
            it.status == LearningStatus.REJECTED
        }

        val target = rejected
            ?: entries
                .filter { it.status == LearningStatus.HYPOTHESIS }
                .minByOrNull { it.evidenceCount }
            ?: entries.firstOrNull {
                it.status == LearningStatus.DEVELOPING
            }
            ?: return false

        entries.remove(target)
        evidenceIds.remove(target.id to target.subject)

        return true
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

    @Synchronized
    fun getMaximumLearnings(): Int =
        MAX_LEARNINGS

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
