
package com.capri.assistant.experience

/**
 * CAPRI EXPERIENCE
 * Gestiona las experiencias temporales de CAPRI.
 */

enum class ExperienceType {
    CONVERSATION,
    DISCOVERY,
    PREFERENCE,
    ACHIEVEMENT,
    REFLECTION
}

data class CapriExperienceEntry(
    val id: String,
    val description: String,
    val type: ExperienceType,
    val importance: Int = 5,
    val confirmed: Boolean = false
)

object CapriExperience {

    private val experiences =
        mutableListOf<CapriExperienceEntry>()

    fun register(
        id: String,
        description: String,
        type: ExperienceType,
        importance: Int = 5,
        confirmed: Boolean = false
    ): CapriExperienceEntry? {

        if (id.isBlank() || description.isBlank()) {
            return null
        }

        if (experiences.any { it.id == id }) {
            return null
        }

        val experience = CapriExperienceEntry(
            id = id,
            description = description,
            type = type,
            importance = importance.coerceIn(1, 10),
            confirmed = confirmed
        )

        experiences.add(experience)

        return experience
    }

    fun getAll(): List<CapriExperienceEntry> =
        experiences.toList()

    fun getByType(
        type: ExperienceType
    ): List<CapriExperienceEntry> =
        experiences.filter { it.type == type }

    fun getImportant(
        minimumImportance: Int = 7
    ): List<CapriExperienceEntry> =
        experiences.filter {
            it.importance >= minimumImportance.coerceIn(1, 10)
        }

    fun clearAll() {
        experiences.clear()
    }
}

