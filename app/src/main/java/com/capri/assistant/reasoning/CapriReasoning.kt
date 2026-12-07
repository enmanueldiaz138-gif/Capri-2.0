
package com.capri.assistant.reasoning

import java.text.Normalizer
import java.util.Locale

/**
 * CAPRI REASONING 2.1
 *
 * Primera capa de interpretación.
 *
 * Normaliza el mensaje, identifica indicadores
 * y clasifica la intención principal.
 *
 * No representa comprensión semántica completa.
 */

enum class CapriIntent {
    QUESTION,
    CONVERSATION,
    RESEARCH,
    CREATIVE_TASK,
    UNKNOWN
}

data class CapriAnalysis(
    val intent: CapriIntent,
    val requiresInvestigation: Boolean,
    val originalMessage: String
)

object CapriReasoning {

    private val researchIndicators = listOf(
        "investiga",
        "investigar",
        "investigacion",
        "busca informacion",
        "buscar informacion",
        "buscame informacion",
        "averigua",
        "averiguar",
        "consulta",
        "consultar",
        "indaga",
        "indagar"
    )

    private val creativeIndicators = listOf(
        "imagina",
        "imaginar",
        "inventa",
        "inventar",
        "crea",
        "crear",
        "creame",
        "diseña",
        "diseñar",
        "escribe una historia",
        "escribe un cuento",
        "redacta",
        "compone"
    )

    private val questionIndicators = listOf(
        "que",
        "como",
        "por que",
        "cuando",
        "donde",
        "quien",
        "quienes",
        "cual",
        "cuales",
        "cuanto",
        "cuanta",
        "cuantos",
        "cuantas"
    )

    /**
     * Normaliza el texto:
     * - Convierte a minúsculas.
     * - Elimina diferencias entre letras acentuadas.
     * - Elimina espacios sobrantes.
     */

    private fun normalize(text: String): String {

        return Normalizer.normalize(
            text.trim().lowercase(Locale.ROOT),
            Normalizer.Form.NFD
        )
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("\\s+".toRegex(), " ")
    }

    /**
     * Busca frases completas para evitar
     * coincidencias accidentales dentro de palabras.
     */

    private fun containsIndicator(
        text: String,
        indicators: List<String>
    ): Boolean {

        return indicators.any { indicator ->

            val pattern = Regex(
                "(^|[^a-z0-9])" +
                    Regex.escape(indicator) +
                    "([^a-z0-9]|$)"
            )

            pattern.containsMatchIn(text)
        }
    }

    private fun isQuestion(text: String): Boolean {

        if (text.contains("?")) {
            return true
        }

        val cleanText = text.trimStart('¿', '¡', ' ')

        return questionIndicators.any { indicator ->

            cleanText == indicator ||
                cleanText.startsWith("$indicator ")
        }
    }

    /**
     * Analiza el mensaje y selecciona
     * la intención principal detectada.
     *
     * Prioridad:
     * 1. Investigación.
     * 2. Tarea creativa.
     * 3. Pregunta.
     * 4. Conversación.
     * 5. Mensaje vacío o desconocido.
     */

    fun analyze(message: String): CapriAnalysis {

        val text = normalize(message)

        val intent = when {

            text.isBlank() ->
                CapriIntent.UNKNOWN

            containsIndicator(
                text,
                researchIndicators
            ) ->
                CapriIntent.RESEARCH

            containsIndicator(
                text,
                creativeIndicators
            ) ->
                CapriIntent.CREATIVE_TASK

            isQuestion(text) ->
                CapriIntent.QUESTION

            else ->
                CapriIntent.CONVERSATION
        }

        return CapriAnalysis(
            intent = intent,
            requiresInvestigation =
                intent == CapriIntent.RESEARCH,
            originalMessage = message
        )
    }
}
