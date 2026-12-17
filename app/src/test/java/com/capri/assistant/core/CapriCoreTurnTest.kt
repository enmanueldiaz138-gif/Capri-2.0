
package com.capri.assistant.core

import com.capri.assistant.CapriMood
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.reasoning.CapriIntent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Integración real de la personalidad en el flujo:
 * una sola respuesta por turno, sin contradicciones entre
 * el ánimo de la personalidad y la expresión del núcleo.
 */
class CapriCoreTurnTest {

    private val core = CapriCore()

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriContextManager.clear()
    }

    @Test
    fun unaSolaRespuestaPorTurno() {
        val turn = core.generateReply("hola")

        assertNotNull(turn)
        assertTrue(turn!!.replyText.isNotBlank())
        // La respuesta es exactamente la voz de la personalidad.
        assertTrue(turn.replyText.contains("Hola"))
    }

    @Test
    fun elRazonamientoYElNucleoParticipan() {
        val turn = core.generateReply("investiga sobre marte")!!

        assertEquals(CapriIntent.RESEARCH, turn.reasoning.intent)
        assertTrue(turn.reasoning.requiresInvestigation)
        assertNotNull(turn.contextEntry)
    }

    @Test
    fun elAnimoYLaExpresionNuncaSeContradicen() {
        // Regresión del defecto: antes el avatar quedaba NORMAL
        // mientras el texto respondía enfadado.
        val turn = core.generateReply("estoy enojado")!!

        assertEquals(CapriMood.ANGRY, turn.mood)
        assertEquals(CapriExpressionState.ANGRY, turn.expression)
    }

    @Test
    fun consistenciaEnTodosLosEstadosEmocionales() {
        val casos = mapOf(
            "hola" to CapriMood.HAPPY,
            "gracias" to CapriMood.HAPPY,
            "estoy enojado" to CapriMood.ANGRY,
            "sorpréndeme" to CapriMood.SURPRISED,
            "estoy triste" to CapriMood.THINKING,
            "investiga sobre marte" to CapriMood.THINKING
        )

        for ((mensaje, animoEsperado) in casos) {
            val turn = core.generateReply(mensaje)!!
            assertEquals("ánimo de '$mensaje'", animoEsperado, turn.mood)

            if (turn.mood != CapriMood.NORMAL) {
                val esperada = when (turn.mood) {
                    CapriMood.HAPPY -> CapriExpressionState.HAPPY
                    CapriMood.ANGRY -> CapriExpressionState.ANGRY
                    CapriMood.SURPRISED -> CapriExpressionState.SURPRISED
                    CapriMood.THINKING -> CapriExpressionState.THINKING
                    CapriMood.CURIOUS -> CapriExpressionState.CURIOUS
                    CapriMood.NORMAL -> turn.expression
                }
                assertEquals(
                    "expresión coherente para '$mensaje'",
                    esperada, turn.expression
                )
            }
        }
    }

    @Test
    fun conAnimoNormalDecideElAnalisis() {
        // "hasta luego" responde con ánimo NORMAL: la expresión
        // queda en manos del análisis del núcleo.
        val turn = core.generateReply("hasta luego")!!

        assertEquals(CapriMood.NORMAL, turn.mood)
        assertEquals(CapriExpressionState.NORMAL, turn.expression)
    }

    @Test
    fun laRespuestaEmocionalNoEsLaGenerica() {
        val turn = core.generateReply("estoy triste")!!

        assertFalse(
            "La tristeza no debe caer en la respuesta genérica",
            turn.replyText.contains("todavía no tengo inteligencia conectada")
        )
        assertTrue(turn.replyText.contains("cuéntame"))
    }

    @Test
    fun mensajeEnBlancoNoProduceTurno() {
        assertNull(core.generateReply("   "))
    }

    @Test
    fun elTurnoRegistraUsuarioYRespuestaEnContexto() {
        core.generateReply("hola", messageId = "m-turno")

        val entradas = core.getContext()
        assertEquals(2, entradas.size)
        assertNotNull(entradas.find { it.id == "m-turno" })
    }
}
