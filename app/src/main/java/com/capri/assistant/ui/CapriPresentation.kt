package com.capri.assistant.ui

import androidx.annotation.StringRes

import com.capri.assistant.R
import com.capri.assistant.expression.CapriExpressionState

/**
 * DERIVACIÓN DE PRESENTACIÓN (Etapas 9.9B-1 y 9.9B-2).
 *
 * Convierte los estados internos de CAPRI en recursos de interfaz
 * (etiquetas en español y parámetros de animación). Separación de
 * capas:
 *  - Estado interno: [CapriExpressionState] (INTOCABLE aquí).
 *  - Derivación de presentación: este objeto (puro, testeable).
 *  - Componentes visuales: los composables que consumen estos
 *    recursos.
 *
 * Ninguna función de este objeto modifica estados, personalidad ni
 * identidad: solo los traduce a la interfaz.
 */
object CapriPresentation {

    /**
     * Etiqueta visible de cada expresión, en español. Los enums
     * internos conservan sus nombres originales.
     */
    @StringRes
    fun expressionLabel(state: CapriExpressionState): Int = when (state) {
        CapriExpressionState.NORMAL -> R.string.expression_normal
        CapriExpressionState.HAPPY -> R.string.expression_happy
        CapriExpressionState.THINKING -> R.string.expression_thinking
        CapriExpressionState.CURIOUS -> R.string.expression_curious
        CapriExpressionState.SURPRISED -> R.string.expression_surprised
        CapriExpressionState.ANGRY -> R.string.expression_angry
    }

    /**
     * Duración de la transición del avatar (ms). Con las animaciones
     * del sistema desactivadas (o con escala cero) la duración es 0:
     * los estados se muestran directamente, sin transición.
     */
    fun avatarCrossfadeMillis(animationsEnabled: Boolean): Int =
        if (animationsEnabled) 250 else 0

    /** Duración de las transiciones de visibilidad de indicadores (ms). */
    fun indicatorMillis(animationsEnabled: Boolean): Int =
        if (animationsEnabled) 200 else 0
}
