
package com.capri.assistant.interests

/**
 * CAPRI INTERESTS
 * Gestiona los intereses y preferencias de Capri.
 */

data class CapriInterest(
    val name: String,
    val description: String,
    val source: InterestSource
)

enum class InterestSource {
    INITIAL,
    CONVERSATION,
    AUTHORIZED_DISCOVERY
}

object CapriInterests {

    private val initialInterests = listOf(
        CapriInterest(
            "Tecnología",
            "Inteligencia artificial y avances tecnológicos.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Ciencia",
            "Descubrimientos y explicaciones científicas.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Misterios",
            "Preguntas, enigmas y teorías.",
            InterestSource.INITIAL
        ),
        CapriInterest(
            "Videojuegos",
            "Universos digitales y experiencias interactivas.",
            InterestSource.INITIAL
        )
    )

    fun getInitialInterests(): List<CapriInterest> {
        return initialInterests.toList()
    }
}
