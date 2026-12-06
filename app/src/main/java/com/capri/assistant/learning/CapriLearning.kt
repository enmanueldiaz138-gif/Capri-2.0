
package com.capri.assistant.learning

/**
 * CAPRI LEARNING
 * Analiza evidencias y desarrolla aprendizajes temporales.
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
        mutableSetOf<String>()

    fun observe(
        id: String,
        evidenceId: String,
        subject: LearningSubject,
        observation: String,
        containsPrivateData: Boolean = false,
        authorized: Boolean = false
    ): CapriLearningEntry? {

        if (id.isBlank() ||
            evidenceId.isBlank() ||
            observation.isBlank()
        ) return null

        if (containsPrivateData && !authorized) {
            return null
        }

        if (!evidenceIds.add(evidenceId)) {
            return null
        }

        val existing = entries.find {
            it.id == id && it.subject == subject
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
        entries[index] = updated

        return updated
    }

    fun getAll(): List<CapriLearningEntry> =
        entries.toList()

    fun getBySubject(
        subject: LearningSubject
    ): List<CapriLearningEntry> =
        entries.filter { it.subject == subject }

    fun reject(id: String): Boolean {
        val index = entries.indexOfFirst { it.id == id }

        if (index == -1) return false

        entries[index] = entries[index].copy(
            status = LearningStatus.REJECTED
        )

        return true
    }

    fun clearAll() {
        entries.clear()
        evidenceIds.clear()
    }
}
