
package com.capri.assistant.reasoning

/**
 * CAPRI REASONING
 * Analiza el contexto y clasifica las tareas.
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

    fun analyze(message: String): CapriAnalysis {

        val text = message.trim().lowercase()

        val intent = when {
            text.isBlank() -> CapriIntent.UNKNOWN

            listOf(
                "investiga", "investigar",
                "busca información", "averigua"
            ).any { text.contains(it) } ->
                CapriIntent.RESEARCH

            listOf(
                "imagina", "inventa",
                "crea", "diseña"
            ).any { text.contains(it) } ->
                CapriIntent.CREATIVE_TASK

            text.endsWith("?") ||
                text.startsWith("qué ") ||
                text.startsWith("cómo ") ||
                text.startsWith("por qué ") ->
                CapriIntent.QUESTION

            else -> CapriIntent.CONVERSATION
        }

        return CapriAnalysis(
            intent = intent,
            requiresInvestigation = intent == CapriIntent.RESEARCH,
            originalMessage = message
        )
    }
}
