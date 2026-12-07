
package com.capri.assistant.conversation

/**
 * CAPRI CONVERSATION ANALYSIS
 * Analiza mensajes del usuario y detecta posibles aprendizajes.
 */

enum class ConversationSignal {
    PREFERENCE,
    INTEREST,
    DISLIKE,
    CHANGE,
    PERSONAL_FACT,
    NONE
}

data class ConversationObservation(
    val signal: ConversationSignal,
    val subject: String,
    val evidence: String,
    val confidence: Int
)

object CapriConversationAnalysis {

    fun analyze(message: String): ConversationObservation? {

        val text = message.trim().lowercase()

        if (text.isBlank()) return null

        val preferencePatterns = listOf(
            "me gusta",
            "me encanta",
            "prefiero",
            "disfruto"
        )

        val dislikePatterns = listOf(
            "no me gusta",
            "detesto",
            "no soporto",
            "me desagrada"
        )

        val changePatterns = listOf(
            "ya no me gusta",
            "antes me gustaba",
            "ahora prefiero",
            "he cambiado de opinión"
        )

        val interestPatterns = listOf(
            "me interesa",
            "quiero aprender",
            "me gustaría conocer",
            "me llama la atención"
        )

        val signal = when {
            changePatterns.any { text.contains(it) } ->
                ConversationSignal.CHANGE

            dislikePatterns.any { text.contains(it) } ->
                ConversationSignal.DISLIKE

            preferencePatterns.any { text.contains(it) } ->
                ConversationSignal.PREFERENCE

            interestPatterns.any { text.contains(it) } ->
                ConversationSignal.INTEREST

            else -> ConversationSignal.NONE
        }

        if (signal == ConversationSignal.NONE) return null

        return ConversationObservation(
            signal = signal,
            subject = "USER",
            evidence = message.trim(),
            confidence = when (signal) {
                ConversationSignal.CHANGE -> 80
                ConversationSignal.PREFERENCE -> 70
                ConversationSignal.DISLIKE -> 70
                ConversationSignal.INTEREST -> 60
                else -> 0
            }
        )
    }
}

