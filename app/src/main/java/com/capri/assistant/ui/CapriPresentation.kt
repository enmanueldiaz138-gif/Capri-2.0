package com.capri.assistant.ui

import androidx.annotation.StringRes

import com.capri.assistant.R
import com.capri.assistant.expression.CapriExpressionState

/**
 * Modo visual dominante (9.9B-3). PRIORIDAD VISUAL:
 * 1. [SPEAKING] (voice.isSpeaking), 2. [THINKING] (isWaiting),
 * 3. [EMOTION] (expresión emocional vigente).
 */
enum class CapriVisualMode { SPEAKING, THINKING, EMOTION }

/**
 * Estado visual resuelto del ciclo de conversación (9.9B-3).
 *
 * Puro: depende SOLO de sus entradas. No guarda memoria de estados
 * previos, de modo que ningún evento antiguo (generación obsoleta,
 * locución finalizada, callback tardío) puede alterar el resultado
 * si no cambia las entradas actuales.
 */
data class CapriVisualState(
    /** Modo dominante según la prioridad visual. */
    val mode: CapriVisualMode,
    /**
     * Expresión emocional subyacente, tal cual se recibió: ni la
     * habla ni el pensamiento la borran ni la reemplazan.
     */
    val emotion: CapriExpressionState,
    /**
     * Expresión que muestra el avatar. THINKING mientras isWaiting
     * (sin sobrescribir la expresión emocional almacenada); la
     * emoción vigente en el resto de casos. La habla NO sustituye
     * jamás la expresión emocional subyacente.
     */
    val avatarExpression: CapriExpressionState,
    /** Indicador «Capri está hablando…» (señal independiente). */
    val showSpeakingIndicator: Boolean,
    /** Indicador «◈ EN ESPERA…» (supeditado a la prioridad de habla). */
    val showWaitingIndicator: Boolean
)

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

    /**
     * Resuelve el estado visual del ciclo de conversación (9.9B-3).
     *
     * - Prioridad visual: habla > pensamiento > emoción.
     * - Mientras [isWaiting] el avatar muestra THINKING, sin tocar la
     *   expresión emocional almacenada (que se recupera al publicar).
     * - La señal de habla ([isSpeaking]) es independiente de la
     *   emoción: no la borra ni la reemplaza. Al finalizar o
     *   detenerse la voz se muestra la expresión correcta del estado
     *   vigente.
     */
    fun resolve(
        isSpeaking: Boolean,
        isWaiting: Boolean,
        emotion: CapriExpressionState
    ): CapriVisualState {
        val mode = when {
            isSpeaking -> CapriVisualMode.SPEAKING
            isWaiting -> CapriVisualMode.THINKING
            else -> CapriVisualMode.EMOTION
        }
        return CapriVisualState(
            mode = mode,
            emotion = emotion,
            avatarExpression = if (isWaiting) {
                CapriExpressionState.THINKING
            } else {
                emotion
            },
            showSpeakingIndicator = isSpeaking,
            showWaitingIndicator = isWaiting && !isSpeaking
        )
    }
}
