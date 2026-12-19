
package com.capri.assistant.interests

/**
 * CAPRI INTERESTS 2.1
 *
 * Gestiona los intereses propios de CAPRI.
 *
 * Los intereses del usuario y los de CAPRI
 * permanecen separados.
 *
 * Los cambios son temporales.
 *
 * Almacenamiento limitado:
 * - Máximo [MAX_INTERESTS] intereses.
 * - Máximo [MAX_EVIDENCE_PER_INTEREST] evidencias por interés.
 * - Política de expulsión segura: los intereses iniciales y
 *   los establecidos no se eliminan salvo última necesidad.
 */

enum class InterestSource {
    INITIAL,
    CONVERSATION,
    AUTHORIZED_DISCOVERY
}

enum class InterestStatus {
    ACTIVE,
    EXPLORING,
    DEVELOPING,
    ESTABLISHED,
    INACTIVE
}

data class CapriInterest(
    val name: String,
    val description: String,
    val source: InterestSource,
    val evidenceCount: Int = 0,
    val status: InterestStatus = InterestStatus.ACTIVE
)

object CapriInterests {

    private const val DEVELOPING_THRESHOLD = 3
    private const val ESTABLISHED_THRESHOLD = 5

    private const val MAX_INTERESTS = 50
    private const val MAX_EVIDENCE_PER_INTEREST = 25

    private val initialInterests = listOf(
        CapriInterest(
            "Música",
            "Géneros musicales, artistas, instrumentos y descubrimientos.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Tecnología",
            "Inteligencia artificial, programación e innovaciones.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Ciencia",
            "Descubrimientos científicos y preguntas sobre el universo.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Misterios",
            "Enigmas, fenómenos inexplicados y teorías interesantes.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Videojuegos",
            "Universos digitales, historias y experiencias interactivas.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Arte y creatividad",
            "Diseño, anime, ilustración y creación artística.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Historias y cultura",
            "Literatura, mitología, historia y culturas del mundo.",
            InterestSource.INITIAL
        )
    )

    private val interests =
        initialInterests.toMutableList()

    /**
     * Evidencias utilizadas para evitar duplicaciones.
     */
    private val evidenceIds =
        mutableMapOf<String, MutableSet<String>>()

    // CONSULTAS

    @Synchronized
    fun getInitialInterests(): List<CapriInterest> =
        initialInterests.toList()

    @Synchronized
    fun getAllInterests(): List<CapriInterest> =
        interests.toList()

    @Synchronized
    fun getActiveInterests(): List<CapriInterest> =
        interests.filter {
            it.status != InterestStatus.INACTIVE
        }

    @Synchronized
    fun getInterest(name: String): CapriInterest? =
        interests.find {
            it.name.equals(name.trim(), ignoreCase = true)
        }

    @Synchronized
    fun getInterestsBySource(
        source: InterestSource
    ): List<CapriInterest> =
        interests.filter {
            it.source == source
        }

    @Synchronized
    fun getInterestsByStatus(
        status: InterestStatus
    ): List<CapriInterest> =
        interests.filter {
            it.status == status
        }

    // DESARROLLO DE INTERESES

    /**
     * Registra una evidencia sobre un interés.
     *
     * Una conversación aislada no consolida
     * automáticamente un interés.
     *
     * Los identificadores diferentes evitan
     * duplicaciones, pero no garantizan que
     * las evidencias sean independientes o fiables.
     */

    @Synchronized
    fun registerEvidence(
        name: String,
        description: String,
        evidenceId: String,
        source: InterestSource
    ): CapriInterest? {

        if (
            name.isBlank() ||
            description.isBlank() ||
            evidenceId.isBlank()
        ) return null

        if (
            source != InterestSource.CONVERSATION &&
            source != InterestSource.AUTHORIZED_DISCOVERY
        ) return null

        val normalizedName = name.trim().lowercase()

        val registeredEvidence =
            evidenceIds.getOrPut(normalizedName) {
                mutableSetOf()
            }

        if (!registeredEvidence.add(evidenceId)) {
            return null
        }

        // Un interés saturado no acepta más evidencias.
        if (registeredEvidence.size > MAX_EVIDENCE_PER_INTEREST) {
            registeredEvidence.remove(evidenceId)
            return null
        }

        val existing = interests.find {
            it.name.equals(name.trim(), ignoreCase = true)
        }

        // Crear un interés nuevo en exploración.

        if (existing == null) {

            // Expulsión segura si el almacén está lleno.
            if (interests.size >= MAX_INTERESTS && !evictOne()) {
                // Solo quedan intereses iniciales/establecidos:
                // no se elimina ninguno; se rechaza el alta.
                registeredEvidence.remove(evidenceId)
                return null
            }

            val newInterest = CapriInterest(
                name = name.trim(),
                description = description.trim(),
                source = source,
                evidenceCount = 1,
                status = InterestStatus.EXPLORING
            )

            interests.add(newInterest)

            return newInterest
        }

        // Un interés abandonado no se reactiva
        // automáticamente por recibir evidencias.

        if (existing.status == InterestStatus.INACTIVE) {
            registeredEvidence.remove(evidenceId)
            return null
        }

        val updatedCount = existing.evidenceCount + 1

        val updatedStatus = calculateStatus(updatedCount)

        val updated = existing.copy(
            evidenceCount = updatedCount,
            status = updatedStatus
        )

        val index = interests.indexOf(existing)

        if (index == -1) return null

        interests[index] = updated

        return updated
    }

    private fun calculateStatus(
        evidenceCount: Int
    ): InterestStatus {

        return when {
            evidenceCount >= ESTABLISHED_THRESHOLD ->
                InterestStatus.ESTABLISHED

            evidenceCount >= DEVELOPING_THRESHOLD ->
                InterestStatus.DEVELOPING

            else ->
                InterestStatus.EXPLORING
        }
    }

    /**
     * Expulsión segura para dejar sitio a un interés nuevo.
     *
     * Orden: abandonados → en exploración con menos evidencia →
     * en desarrollo. Los intereses iniciales y los establecidos
     * se conservan.
     */

    private fun evictOne(): Boolean {

        val target =
            interests.firstOrNull {
                it.status == InterestStatus.INACTIVE
            }
                ?: interests
                    .filter {
                        it.status == InterestStatus.EXPLORING &&
                            it.source != InterestSource.INITIAL
                    }
                    .minByOrNull { it.evidenceCount }
                ?: interests.firstOrNull {
                    it.status == InterestStatus.DEVELOPING &&
                        it.source != InterestSource.INITIAL
                }
                ?: return false

        interests.remove(target)
        evidenceIds.remove(target.name.trim().lowercase())

        return true
    }

    // ABANDONO DE INTERESES

    @Synchronized
    fun retireInterest(name: String): Boolean {

        val index = interests.indexOfFirst {
            it.name.equals(name.trim(), ignoreCase = true)
        }

        if (index == -1) return false

        val existing = interests[index]

        if (existing.status == InterestStatus.INACTIVE) {
            return false
        }

        interests[index] = existing.copy(
            status = InterestStatus.INACTIVE
        )

        return true
    }

    // RECUPERACIÓN DE INTERESES

    @Synchronized
    fun restoreInterest(name: String): Boolean {

        val index = interests.indexOfFirst {
            it.name.equals(name.trim(), ignoreCase = true)
        }

        if (index == -1) return false

        val existing = interests[index]

        if (existing.status != InterestStatus.INACTIVE) {
            return false
        }

        interests[index] = existing.copy(
            status = calculateStatus(existing.evidenceCount)
        )

        return true
    }

    // EVIDENCIAS

    @Synchronized
    fun getEvidenceCount(name: String): Int =
        evidenceIds[name.trim().lowercase()]?.size ?: 0

    // ESTADÍSTICAS

    @Synchronized
    fun getInterestCount(): Int =
        interests.size

    @Synchronized
    fun getActiveInterestCount(): Int =
        interests.count {
            it.status != InterestStatus.INACTIVE
        }

    @Synchronized
    fun getMaximumInterests(): Int =
        MAX_INTERESTS

    // LIMPIEZA

    @Synchronized
    fun clearDevelopedInterests() {

        interests.removeAll {
            it.source != InterestSource.INITIAL
        }

        evidenceIds.clear()

        // Los intereses iniciales se conservan.
    }

    /**
     * Restaura el estado inicial de fábrica:
     * solo los intereses iniciales, sin evidencias.
     */
    @Synchronized
    fun resetToInitial() {

        interests.clear()
        interests.addAll(initialInterests)
        evidenceIds.clear()
    }
}
