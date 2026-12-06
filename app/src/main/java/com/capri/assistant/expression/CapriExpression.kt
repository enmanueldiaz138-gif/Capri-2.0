package com.capri.assistant.expression

/**
 * CAPRI EXPRESSION
 * Gestiona los estados visuales de Capri.
 */

enum class CapriExpressionState {
    NORMAL,
    HAPPY,
    THINKING,
    CURIOUS,
    SURPRISED,
    ANGRY
}

object CapriExpression {

    fun imageFor(
        state: CapriExpressionState
    ): String {
        return when (state) {
            CapriExpressionState.NORMAL ->
                "capri_normal"

            CapriExpressionState.HAPPY ->
                "capri_feliz"

            CapriExpressionState.THINKING ->
                "capri_seria"

            CapriExpressionState.CURIOUS ->
                "capri_curiosa"

            CapriExpressionState.SURPRISED ->
                "capri_sorprendida"

            CapriExpressionState.ANGRY ->
                "capri_enojada"
        }
    }
}
