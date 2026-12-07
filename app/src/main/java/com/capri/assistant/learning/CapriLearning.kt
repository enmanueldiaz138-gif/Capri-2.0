
package com.capri.assistant.learning

/**
 * CAPRI LEARNING 2.0
 *
 * Gestiona aprendizajes temporales y sus evidencias.
 * Mantiene separados los aprendizajes del usuario y de CAPRI.
 *
 * Los datos siguen siendo temporales y se pierden
 * cuando el proceso de la aplicación termina.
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

    // Evidencias independientes para cada aprendizaje.

    private val evidenceIds =
        mutableMapOf<Pair<String, LearningSubject>, MutableSet<String>>()

    /**
     * Registra una evidencia nueva.
     *
     * Un identificador de evidencia solo puede utilizarse
     * una vez dentro del mismo aprendizaje.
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

        // Un aprendizaje rechazado no puede reactivarse
        // acumulando nuevas evidencias.

        if (existing?.status == LearningStatus.REJECTED) {
            return null
        }

        val key = id to subject

        val registeredEvidence =
            evidenceIds.getOrPut(key) {
                mutableSetOf()
            }

        // Evitar evidencias repetidas.

        if (!registeredEvidence.add(evidenceId)) {
            return null
        }

        // Crear un aprendizaje nuevo.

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

        // Actualizar un aprendizaje existente.

        val updatedCount = existing.evidenceCount + 1

        val updatedStatus = when {
            updatedCount >= 5 ->
                LearningStatus.ESTABLISHED

            updatedCount >= 3 ->
                LearningStatus.DEVELOPING

            else ->
                LearningStatus.HYPOTHESIS
        }

        val updated = existing.copy(
            evidenceCount = updatedCount,
            status = updatedStatus
        )

        val index = entries.indexOf(existing)

        if (index == -1) return null

        entries[index] = updated

        return updated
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

    // RECHAZO DE APRENDIZAJES

    /**
     * Rechaza un aprendizaje cuando su identificador
     * corresponde a una sola entrada.
     *
     * Si hay varias entradas con el mismo ID,
     * se debe especificar el sujeto.
     */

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
