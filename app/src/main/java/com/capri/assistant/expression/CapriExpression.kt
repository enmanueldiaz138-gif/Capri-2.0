
package com.capri.assistant.expression

import androidx.annotation.DrawableRes

import com.capri.assistant.R

/**
 * CAPRI EXPRESSION
 * Gestiona los estados visuales de Capri.
 *
 * Devuelve identificadores de recursos tipados
 * (@DrawableRes) en lugar de nombres por cadena:
 * un recurso renombrado se detecta en compilación,
 * no como un fallo en tiempo de ejecución.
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

    @DrawableRes
    fun imageFor(
        state: CapriExpressionState
    ): Int {
        return when (state) {
            CapriExpressionState.NORMAL ->
                R.drawable.capri_normal

            CapriExpressionState.HAPPY ->
                R.drawable.capri_feliz

            CapriExpressionState.THINKING ->
                R.drawable.capri_seria

            CapriExpressionState.CURIOUS ->
                R.drawable.capri_curiosa

            CapriExpressionState.SURPRISED ->
                R.drawable.capri_sorprendida

            CapriExpressionState.ANGRY ->
                R.drawable.capri_enojada
        }
    }
}
