
package com.capri.assistant.conversation

import java.text.Normalizer
import java.util.Locale

import com.capri.assistant.learning.LearningSubject

/**
 * CAPRI CONVERSATION ANALYSIS 2.2
 *
 * Detecta posibles señales conversacionales:
 * preferencias, intereses, rechazos y cambios.
 *
 * Las observaciones son heurísticas, no certezas.
 * No registra aprendizajes automáticamente.
 * No confirma hechos personales por sí sola.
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
    val subject: LearningSubject,
    val evidence: String,
    val confidence: Int,
    val context: ConversationContext = ConversationContext.DIRECT
)

object CapriConversationAnalysis {

    // NORMALIZACIÓN

    private fun normalize(text: String): String {
        return Normalizer.normalize(
            text.lowercase(Locale.ROOT),
            Normalizer.Form.NFD
        )
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Busca frases completas.
     * Evita coincidencias accidentales dentro de palabras.
     */

    private fun containsPhrase(
        text: String,
        phrase: String
    ): Boolean {

        val normalizedPhrase = normalize(phrase)

        val pattern = Regex(
            "(?<![\\p{L}\\p{N}])" +
                Regex.escape(normalizedPhrase) +
                "(?![\\p{L}\\p{N}])"
        )

        return pattern.containsMatchIn(text)
    }

    private fun containsAny(
        text: String,
        patterns: List<String>
    ): Boolean {

        return patterns.any {
            containsPhrase(text, it)
        }
    }

    // PATRONES DE DETECCIÓN

    private val changePatterns = listOf(
        "ya no me gusta",
        "ya no me gustan",
        "antes me gustaba",
        "antes me gustaban",
        "ahora prefiero",
        "he cambiado de opinion",
        "mi opinion ha cambiado",
        "ya no prefiero",
        "ahora me gusta mas",
        "ahora me gusta menos",
        "ahora pienso diferente",
        "ya no pienso igual"
    )

    private val dislikePatterns = listOf(
        "no me gusta",
        "no me gustan",
        "detesto",
        "no soporto",
        "me desagrada",
        "no me encanta",
        "no me encantan",
        "me disgusta",
        "no disfruto",
        "me molesta"
    )

    private val interestPatterns = listOf(
        "me interesa",
        "me interesan",
        "quiero aprender",
        "me gustaria conocer",
        "me gustaria aprender",
        "me llama la atencion",
        "tengo curiosidad por",
        "quiero investigar",
        "me interesa descubrir",
        "quiero conocer mas"
    )

    private val preferencePatterns = listOf(
        "me gusta",
        "me gustan",
        "me encanta",
        "me encantan",
        "prefiero",
        "disfruto",
        "me agrada",
        "me agradan"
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
        "posiblemente",
        "no tengo claro si",
        "no estoy convencido",
        "no estoy convencida"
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
        "hipoteticamente",
        "pongamos que",
        "en un caso hipotetico"
    )

    // FILTROS

    private val questionPatterns = listOf(
        "que ",
        "como ",
        "por que ",
        "cuando ",
        "donde ",
        "quien ",
        "cual ",
        "cuanto ",
        "cuanta ",
        "cuantos ",
        "cuantas ",
        "te gusta",
        "te gustan",
        "sabes si"
    )

    /**
     * Comprueba si el mensaje tiene estructura interrogativa.
     */

    private fun isQuestion(
        original: String,
        normalized: String
    ): Boolean {

        if (
            original.contains("?") ||
            original.contains("¿")
        ) {
            return true
        }

        return questionPatterns.any { pattern ->
            normalized.startsWith(pattern)
        }
    }

    /**
     * Elimina fragmentos entre comillas para evitar
     * atribuir al usuario frases que solamente está citando.
     */

    private fun removeQuotedFragments(text: String): String {

        return text.replace(
            Regex(
                "\"[^\"]*\"|" +
                    "“[^”]*”|" +
                    "‘[^’]*’|" +
                    "«[^»]*»"
            ),
            " "
        )
    }

    private fun isEntirelyQuoted(text: String): Boolean {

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

    // ANÁLISIS PRINCIPAL

    fun analyze(
        message: String
    ): ConversationObservation? {

        val original = message.trim()

        if (original.isBlank()) {
            return null
        }

        if (isEntirelyQuoted(original)) {
            return null
        }

        val normalizedOriginal = normalize(original)

        // Evitar atribuciones de frases citadas.
        val filteredMessage = removeQuotedFragments(original)
        val text = normalize(filteredMessage)

        if (text.isBlank()) {
            return null
        }

        // Evitar atribuir preferencias de terceros.
        if (containsAny(text, thirdPartyPatterns)) {
            return null
        }

        // Evitar escenarios hipotéticos.
        if (containsAny(text, hypotheticalPatterns)) {
            return null
        }

        // Evitar interpretar preguntas como afirmaciones.
        if (isQuestion(original, normalizedOriginal)) {
            return null
        }

        val uncertain = containsAny(
            text,
            uncertaintyPatterns
        )

        // Clasificación con prioridad.
        val signal = when {

            containsAny(text, changePatterns) ->
                ConversationSignal.CHANGE

            containsAny(text, dislikePatterns) ->
                ConversationSignal.DISLIKE

            containsAny(text, interestPatterns) ->
                ConversationSignal.INTEREST

            containsAny(text, preferencePatterns) ->
                ConversationSignal.PREFERENCE

            // Los gustos expresados únicamente en pasado
            // no se consideran preferencias actuales.
            containsAny(text, pastPatterns) ->
                return null

            else ->
                ConversationSignal.NONE
        }

        if (signal == ConversationSignal.NONE) {
            return null
        }

        // La incertidumbre reduce la confianza.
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
            subject = LearningSubject.USER,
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
