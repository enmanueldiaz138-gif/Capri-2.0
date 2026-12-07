
package com.capri.assistant.conversation

/**
 * CAPRI CONVERSATION ANALYSIS 2.0
 *
 * Detecta preferencias, intereses, rechazos y cambios.
 * Comprueba el contexto antes de generar una observación.
 *
 * No realiza aprendizajes automáticamente.
 */

enum class ConversationSignal {
    PREFERENCE,
    INTEREST,
    DISLIKE,
    CHANGE,
    PERSONAL_FACT,
    NONE
}

enum class ConversationContext {
    DIRECT,
    UNCERTAIN
}

data class ConversationObservation(
    val signal: ConversationSignal,
    val subject: String,
    val evidence: String,
    val confidence: Int,
    val context: ConversationContext = ConversationContext.DIRECT
)

object CapriConversationAnalysis {

    private val changePatterns = listOf(
        "ya no me gusta",
        "antes me gustaba",
        "ahora prefiero",
        "he cambiado de opinion",
        "he cambiado de opinión",
        "ya no prefiero"
    )

    private val dislikePatterns = listOf(
        "no me gusta",
        "detesto",
        "no soporto",
        "me desagrada",
        "no me encanta"
    )

    private val preferencePatterns = listOf(
        "me gusta",
        "me encanta",
        "prefiero",
        "disfruto"
    )

    private val interestPatterns = listOf(
        "me interesa",
        "quiero aprender",
        "me gustaria conocer",
        "me gustaría conocer",
        "me llama la atencion",
        "me llama la atención"
    )

    private val uncertaintyPatterns = listOf(
        "no se si",
        "no sé si",
        "quizas",
        "quizás",
        "tal vez",
        "puede que",
        "creo que",
        "no estoy seguro",
        "no estoy segura",
        "supongo que",
        "a lo mejor"
    )

    private val thirdPartyPatterns = listOf(
        "mi amigo",
        "mi amiga",
        "mi hermano",
        "mi hermana",
        "mi padre",
        "mi papa",
        "mi papá",
        "mi madre",
        "mi mama",
        "mi mamá",
        "mi compañero",
        "mi compañera",
        "mi primo",
        "mi prima",
        "mi pareja",
        "otra persona",
        "otras personas",
        "a el le gusta",
        "a él le gusta",
        "a ella le gusta",
        "ellos prefieren",
        "ellas prefieren"
    )

    private val hypotheticalPatterns = listOf(
        "imagina que",
        "supongamos que",
        "si me gustara",
        "si me gustase",
        "si yo fuera",
        "en una historia",
        "por ejemplo"
    )

    fun analyze(
        message: String
    ): ConversationObservation? {

        val original = message.trim()
        val text = original.lowercase()

        if (text.isBlank()) return null

        // Evitar atribuir a USER preferencias de otras personas.

        if (thirdPartyPatterns.any { text.contains(it) }) {
            return null
        }

        // Evitar interpretar citas como afirmaciones personales.

        val containsQuotes =
            text.contains("\"") ||
            text.contains("“") ||
            text.contains("”") ||
            text.contains("‘") ||
            text.contains("’")

        if (containsQuotes) return null

        // Evitar interpretar situaciones imaginarias como hechos.

        if (hypotheticalPatterns.any { text.contains(it) }) {
            return null
        }

        // Clasificar la señal.

        val signal = when {
            changePatterns.any { text.contains(it) } ->
                ConversationSignal.CHANGE

            dislikePatterns.any { text.contains(it) } ->
                ConversationSignal.DISLIKE

            preferencePatterns.any { text.contains(it) } ->
                ConversationSignal.PREFERENCE

            interestPatterns.any { text.contains(it) } ->
                ConversationSignal.INTEREST

            else ->
                ConversationSignal.NONE
        }

        if (signal == ConversationSignal.NONE) {
            return null
        }

        // Detectar incertidumbre.

        val uncertain =
            uncertaintyPatterns.any { text.contains(it) }

        val confidence = if (uncertain) {
            25
        } else {
            when (signal) {
                ConversationSignal.CHANGE -> 80
                ConversationSignal.PREFERENCE -> 70
                ConversationSignal.DISLIKE -> 70
                ConversationSignal.INTEREST -> 60
                else -> 0
            }
        }

        return ConversationObservation(
            signal = signal,
            subject = "USER",
            evidence = original,
            confidence = confidence,
            context = if (uncertain) {
                ConversationContext.UNCERTAIN
            } else {
                ConversationContext.DIRECT
            }
        )
    }
}
