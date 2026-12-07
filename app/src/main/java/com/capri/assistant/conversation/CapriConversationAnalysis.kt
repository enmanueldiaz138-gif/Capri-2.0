
package com.capri.assistant.conversation

import java.text.Normalizer
import java.util.Locale

/**
 * CAPRI CONVERSATION ANALYSIS 2.1
 *
 * Analiza señales conversacionales.
 * Distingue preferencias, intereses, rechazos y cambios.
 *
 * No realiza aprendizajes automáticamente.
 * Sus resultados son observaciones heurísticas,
 * no certezas sobre el usuario.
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

    private fun normalize(text: String): String {
        return Normalizer.normalize(
            text.lowercase(Locale.ROOT),
            Normalizer.Form.NFD
        ).replace(Regex("\\p{Mn}+"), "")
    }

    private fun containsPhrase(
        text: String,
        phrase: String
    ): Boolean {
        val escaped = Regex.escape(phrase)

        return Regex(
            "(?<![\\p{L}\\p{N}])$escaped(?![\\p{L}\\p{N}])"
        ).containsMatchIn(text)
    }

    private fun containsAny(
        text: String,
        patterns: List<String>
    ): Boolean {
        return patterns.any {
            containsPhrase(text, it)
        }
    }

    private val changePatterns = listOf(
        "ya no me gusta",
        "antes me gustaba",
        "ahora prefiero",
        "he cambiado de opinion",
        "ya no prefiero",
        "ahora me gusta mas",
        "ahora me gusta menos",
        "mi opinion ha cambiado"
    )

    private val dislikePatterns = listOf(
        "no me gusta",
        "no me gustan",
        "detesto",
        "no soporto",
        "me desagrada",
        "no me encanta",
        "me disgusta",
        "no disfruto"
    )

    private val preferencePatterns = listOf(
        "me gusta",
        "me gustan",
        "me encanta",
        "me encantan",
        "prefiero",
        "disfruto",
        "me agrada"
    )

    private val interestPatterns = listOf(
        "me interesa",
        "me interesan",
        "quiero aprender",
        "me gustaria conocer",
        "me gustaria aprender",
        "me llama la atencion",
        "tengo curiosidad por",
        "quiero investigar"
    )

    private val pastPatterns = listOf(
        "me gustaba",
        "me gustaban",
        "me encantaba",
        "me encantaban",
        "preferia",
        "disfrutaba"
    )

    private val uncertaintyPatterns = listOf(
        "no se si",
        "quizas",
        "tal vez",
        "puede que",
        "creo que",
        "no estoy seguro",
        "no estoy segura",
        "supongo que",
        "a lo mejor",
        "posiblemente"
    )

    private val thirdPartyPatterns = listOf(
        "mi amigo",
        "mi amiga",
        "mi hermano",
        "mi hermana",
        "mi padre",
        "mi papa",
        "mi madre",
        "mi mama",
        "mi compañero",
        "mi compañera",
        "mi primo",
        "mi prima",
        "mi pareja",
        "otra persona",
        "otras personas",
        "a el le gusta",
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
        "por ejemplo",
        "finge que",
        "hipoteticamente"
    )

    private val preferenceQuestionPatterns = listOf(
        "te gusta",
        "te gustan",
        "me gusta",
        "me gustan",
        "que prefiero",
        "que me gusta",
        "que me interesa",
        "crees que me gusta",
        "sabes que me gusta"
    )

    private fun isQuoted(text: String): Boolean {
        val trimmed = text.trim()

        val quotePairs = listOf(
            '"' to '"',
            '“' to '”',
            '‘' to '’',
            '«' to '»'
        )

        return quotePairs.any { (start, end) ->
            trimmed.length >= 2 &&
                trimmed.first() == start &&
                trimmed.last() == end
        }
    }

    fun analyze(
        message: String
    ): ConversationObservation? {

        val original = message.trim()

        if (original.isBlank()) return null

        val text = normalize(original)

        // Evitar citas completas.
        if (isQuoted(original)) return null

        // Evitar atribuir preferencias de terceros.
        if (containsAny(text, thirdPartyPatterns)) {
            return null
        }

        // Evitar situaciones hipotéticas.
        if (containsAny(text, hypotheticalPatterns)) {
            return null
        }

        // Evitar interpretar preguntas como preferencias afirmadas.
        if (
            original.contains("?") &&
            containsAny(text, preferenceQuestionPatterns)
        ) {
            return null
        }

        // Detectar incertidumbre.
        val uncertain =
            containsAny(text, uncertaintyPatterns)

        // Clasificar dando prioridad a cambios y rechazos.
        val signal = when {

            containsAny(text, changePatterns) ->
                ConversationSignal.CHANGE

            containsAny(text, dislikePatterns) ->
                ConversationSignal.DISLIKE

            containsAny(text, interestPatterns) ->
                ConversationSignal.INTEREST

            containsAny(text, preferencePatterns) ->
                ConversationSignal.PREFERENCE

            // Los gustos expresados solamente en pasado
            // no se consideran preferencias actuales.
            containsAny(text, pastPatterns) ->
                return null

            else ->
                ConversationSignal.NONE
        }

        if (signal == ConversationSignal.NONE) {
            return null
        }

        val confidence = if (uncertain) {
            25
        } else {
            when (signal) {
                ConversationSignal.CHANGE -> 80
                ConversationSignal.DISLIKE -> 70
                ConversationSignal.PREFERENCE -> 70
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
