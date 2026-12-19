
package com.capri.assistant.reasoning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapriReasoningTest {

    @Test
    fun investigacionDetectada() {
        val analisis = CapriReasoning.analyze("investiga sobre marte")

        assertEquals(CapriIntent.RESEARCH, analisis.intent)
        assertTrue(analisis.requiresInvestigation)
    }

    @Test
    fun tareaCreativaDetectada() {
        val analisis = CapriReasoning.analyze("escribe una historia sobre dragones")

        assertEquals(CapriIntent.CREATIVE_TASK, analisis.intent)
        assertFalse(analisis.requiresInvestigation)
    }

    @Test
    fun preguntaDetectada() {
        val analisis = CapriReasoning.analyze("qué es un agujero negro?")

        assertEquals(CapriIntent.QUESTION, analisis.intent)
    }

    @Test
    fun preguntaSinSignosDetectada() {
        val analisis = CapriReasoning.analyze("por qué llueve")

        assertEquals(CapriIntent.QUESTION, analisis.intent)
    }

    @Test
    fun conversacionPorDefecto() {
        val analisis = CapriReasoning.analyze("hola capri")

        assertEquals(CapriIntent.CONVERSATION, analisis.intent)
    }

    @Test
    fun mensajeVacioDesconocido() {
        val analisis = CapriReasoning.analyze("   ")

        assertEquals(CapriIntent.UNKNOWN, analisis.intent)
        assertFalse(analisis.requiresInvestigation)
    }

    @Test
    fun laInvestigacionTienePrioridadSobreLaPregunta() {
        // Prioridad documentada: investigación > creativa > pregunta.
        val analisis = CapriReasoning.analyze("¿qué es la investigación de mercados?")

        assertEquals(CapriIntent.RESEARCH, analisis.intent)
    }

    @Test
    fun normalizacionDeAcentosYMayusculas() {
        val analisis = CapriReasoning.analyze("¡INVESTIGA sobre economía!")

        assertEquals(CapriIntent.RESEARCH, analisis.intent)
    }

    @Test
    fun elMensajeOriginalSeConserva() {
        val original = "  Hola Capri  "
        val analisis = CapriReasoning.analyze(original)

        assertEquals(original, analisis.originalMessage)
    }

    @Test
    fun indicadorDentroDePalabraNoCuenta() {
        // "investigar" no debe coincidir dentro de otra palabra.
        val analisis = CapriReasoning.analyze("reinvestigaciones varias")

        assertEquals(CapriIntent.CONVERSATION, analisis.intent)
    }
}
