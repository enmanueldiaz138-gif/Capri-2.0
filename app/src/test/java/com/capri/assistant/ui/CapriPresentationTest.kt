package com.capri.assistant.ui

import com.capri.assistant.expression.CapriExpressionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Derivación de presentación (Etapas 9.9B-1 y 9.9B-2).
 *
 * Determinista: sin hilos ni temporizaciones.
 */
class CapriPresentationTest {

    @Test
    fun lasSeisExpresionesTienenEtiquetaPropiaEnEspanol() {
        val etiquetas = CapriExpressionState.entries
            .map { CapriPresentation.expressionLabel(it) }

        assertEquals(6, etiquetas.size)
        // Cada expresión tiene su propia etiqueta (sinónimos o
        // recursos compartidos indicarían un error de traducción).
        assertEquals(6, etiquetas.toSet().size)
        assertTrue(etiquetas.all { it != 0 })
    }

    @Test
    fun conAnimacionesLaTransicionDelAvatarDuraEntre200y300ms() {
        val ms = CapriPresentation.avatarCrossfadeMillis(animationsEnabled = true)
        assertTrue("duración inesperada: $ms", ms in 200..300)
    }

    @Test
    fun sinAnimacionesDelSistemaNoHayTransicion() {
        assertEquals(0, CapriPresentation.avatarCrossfadeMillis(animationsEnabled = false))
        assertEquals(0, CapriPresentation.indicatorMillis(animationsEnabled = false))
    }

    @Test
    fun losIndicadoresUsanTransicionesCortas() {
        val ms = CapriPresentation.indicatorMillis(animationsEnabled = true)
        assertTrue("duración inesperada: $ms", ms in 100..300)
    }

    @Test
    fun losEstadosInternosDeExpresionNoCambian() {
        // Guarda de compatibilidad: la implementación visual NO debe
        // renombrar ni ampliar los estados internos (9.9B-1/2).
        assertEquals(
            listOf(
                CapriExpressionState.NORMAL,
                CapriExpressionState.HAPPY,
                CapriExpressionState.THINKING,
                CapriExpressionState.CURIOUS,
                CapriExpressionState.SURPRISED,
                CapriExpressionState.ANGRY
            ),
            CapriExpressionState.entries.toList()
        )
    }
}
