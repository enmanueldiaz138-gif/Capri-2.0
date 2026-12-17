
package com.capri.assistant.experience

/**
 * CAPRI EXPERIENCE 2.1
 *
 * Gestiona las experiencias temporales de CAPRI.
 * No convierte automáticamente las experiencias
 * en conocimientos ni en hechos confirmados.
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
    val confirmed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

object CapriExperience {

    private const val MAX_EXPERIENCES = 60

    private val experiences =
        mutableListOf<CapriExperienceEntry>()

    /**
     * Registra una experiencia nueva, siempre NO confirmada.
     * Los identificadores duplicados son rechazados.
     *
     * La confirmación es una acción explícita y verificable
     * del usuario: se realiza mediante [confirm]. Un parámetro
     * programático nunca equivale a consentimiento.
     */
    @Synchronized
    fun register(
        id: String,
        description: String,
        type: ExperienceType,
        importance: Int = 5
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
            confirmed = false
        )

        experiences.add(experience)

        limitExperiences()

        return experience
    }

    /**
     * Evita que el almacenamiento temporal crezca
     * indefinidamente.
     *
     * Prioriza conservar las experiencias importantes.
     */
    private fun limitExperiences() {

        while (experiences.size > MAX_EXPERIENCES) {

            val oldestLeastImportant = experiences.minWithOrNull(
                compareBy<CapriExperienceEntry> { it.importance }
                    .thenBy { it.createdAt }
            )

            if (oldestLeastImportant != null) {
                experiences.remove(oldestLeastImportant)
            } else {
                break
            }
        }
    }

    @Synchronized
    fun getAll(): List<CapriExperienceEntry> =
        experiences.toList()

    @Synchronized
    fun getById(
        id: String
    ): CapriExperienceEntry? =
        experiences.firstOrNull { it.id == id }

    @Synchronized
    fun getByType(
        type: ExperienceType
    ): List<CapriExperienceEntry> =
        experiences.filter { it.type == type }

    @Synchronized
    fun getImportant(
        minimumImportance: Int = 7
    ): List<CapriExperienceEntry> =
        experiences.filter {
            it.importance >= minimumImportance.coerceIn(1, 10)
        }

    @Synchronized
    fun getRecent(
        limit: Int = 10
    ): List<CapriExperienceEntry> =
        experiences
            .takeLast(limit.coerceAtLeast(0))
            .asReversed()

    @Synchronized
    fun getUnconfirmed(): List<CapriExperienceEntry> =
        experiences.filter { !it.confirmed }

    /**
     * Confirma una experiencia específica.
     */
    @Synchronized
    fun confirm(
        id: String
    ): CapriExperienceEntry? {

        val index = experiences.indexOfFirst { it.id == id }

        if (index == -1) {
            return null
        }

        val updated = experiences[index].copy(
            confirmed = true
        )

        experiences[index] = updated

        return updated
    }

    /**
     * Elimina una experiencia específica.
     */
    @Synchronized
    fun remove(
        id: String
    ): Boolean =
        experiences.removeAll { it.id == id }

    @Synchronized
    fun getExperienceCount(): Int =
        experiences.size

    @Synchronized
    fun getMaximumExperiences(): Int =
        MAX_EXPERIENCES

    @Synchronized
    fun clearAll() {
        experiences.clear()
    }
}
