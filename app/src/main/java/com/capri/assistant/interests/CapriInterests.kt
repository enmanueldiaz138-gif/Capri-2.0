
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

    fun getInitialInterests(): List<CapriInterest> {
        return initialInterests.toList()
    }
}
