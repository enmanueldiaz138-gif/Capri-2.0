
package com.capri.assistant.initiative

/**
 * CAPRI INITIATIVE 2.1
 *
 * Gestiona propuestas e iniciativas de CAPRI.
 * Las propuestas no se ejecutan automáticamente.
 */

enum class ProposalStatus {
    PENDING,
    ACCEPTED,
    REJECTED
}

data class CapriProposal(
    val title: String,
    val reason: String,
    val importance: Int,
    val id: String = java.util.UUID.randomUUID().toString(),
    val status: ProposalStatus = ProposalStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis()
)

object CapriInitiative {

    private const val MAX_PROPOSALS = 30

    private val proposals =
        mutableListOf<CapriProposal>()

    /**
     * Crea y registra una propuesta.
     */
    @Synchronized
    fun createProposal(
        title: String,
        reason: String,
        importance: Int
    ): CapriProposal? {

        if (title.isBlank() || reason.isBlank()) {
            return null
        }

        val normalizedTitle = title.trim()

        if (proposals.any {
                it.title.equals(normalizedTitle, ignoreCase = true) &&
                it.status == ProposalStatus.PENDING
            }) {
            return null
        }

        val proposal = CapriProposal(
            title = normalizedTitle,
            reason = reason.trim(),
            importance = importance.coerceIn(1, 10)
        )

        proposals.add(proposal)

        limitProposals()

        return proposal
    }

    /**
     * Decide si una propuesta puede sugerirse.
     */
    fun shouldSuggest(
        proposal: CapriProposal,
        userIsBusy: Boolean
    ): Boolean {

        return !userIsBusy &&
            proposal.status == ProposalStatus.PENDING &&
            proposal.importance >= 5
    }

    /**
     * Recupera todas las propuestas.
     */
    @Synchronized
    fun getAllProposals(): List<CapriProposal> =
        proposals.toList()

    /**
     * Recupera propuestas pendientes,
     * ordenadas por importancia.
     */
    @Synchronized
    fun getPendingProposals(): List<CapriProposal> =
        proposals
            .filter { it.status == ProposalStatus.PENDING }
            .sortedByDescending { it.importance }

    @Synchronized
    fun getProposal(
        id: String
    ): CapriProposal? =
        proposals.firstOrNull { it.id == id }

    /**
     * Acepta una propuesta.
     * Aceptarla no ejecuta ninguna acción.
     */
    @Synchronized
    fun acceptProposal(
        id: String
    ): CapriProposal? =
        updateStatus(id, ProposalStatus.ACCEPTED)

    /**
     * Descarta una propuesta.
     */
    @Synchronized
    fun rejectProposal(
        id: String
    ): CapriProposal? =
        updateStatus(id, ProposalStatus.REJECTED)

    private fun updateStatus(
        id: String,
        status: ProposalStatus
    ): CapriProposal? {

        val index = proposals.indexOfFirst { it.id == id }

        if (index == -1) {
            return null
        }

        val current = proposals[index]

        if (current.status != ProposalStatus.PENDING) {
            return null
        }

        val updated = current.copy(status = status)

        proposals[index] = updated

        return updated
    }

    @Synchronized
    fun removeProposal(id: String): Boolean =
        proposals.removeAll { it.id == id }

    /**
     * Mantiene un almacenamiento limitado.
     * Prioriza conservar propuestas pendientes e importantes.
     */
    private fun limitProposals() {

        while (proposals.size > MAX_PROPOSALS) {

            val removable = proposals
                .filter { it.status != ProposalStatus.PENDING }
                .minByOrNull { it.createdAt }
                ?: proposals
                    .filter { it.status == ProposalStatus.PENDING }
                    .minWithOrNull(
                        compareBy<CapriProposal> { it.importance }
                            .thenBy { it.createdAt }
                    )

            if (removable != null) {
                proposals.remove(removable)
            } else {
                break
            }
        }
    }

    @Synchronized
    fun getProposalCount(): Int =
        proposals.size

    @Synchronized
    fun clearAll() {
        proposals.clear()
    }
}
