
package com.capri.assistant.initiative

/**
 * CAPRI INITIATIVE
 * Gestiona propuestas e iniciativas.
 */

data class CapriProposal(
    val title: String,
    val reason: String,
    val importance: Int
)

object CapriInitiative {

    fun createProposal(
        title: String,
        reason: String,
        importance: Int
    ): CapriProposal? {

        if (title.isBlank() || reason.isBlank()) {
            return null
        }

        return CapriProposal(
            title = title,
            reason = reason,
            importance = importance.coerceIn(1, 10)
        )
    }

    fun shouldSuggest(
        proposal: CapriProposal,
        userIsBusy: Boolean
    ): Boolean {
        return !userIsBusy && proposal.importance >= 5
    }
}
