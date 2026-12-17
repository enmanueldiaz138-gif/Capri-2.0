
package com.capri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El motor local de respuestas conserva la voz
 * de Capri: joven, juguetona y honesta.
 */
class CapriPersonalityTest {

    @Test
    fun saludoReconocido() {
        val respuesta = CapriPersonality.respond("hola")

        assertTrue(respuesta.text.contains("Hola"))
        assertEquals(CapriMood.HAPPY, respuesta.mood)
    }

    @Test
    fun mensajeVacioEscucha() {
        val respuesta = CapriPersonality.respond("   ")

        assertEquals("Estoy escuchando.", respuesta.text)
        assertEquals(CapriMood.NORMAL, respuesta.mood)
    }

    @Test
    fun normalizaAcentos() {
        val respuesta = CapriPersonality.respond("¿cómo estás?")

        assertEquals(CapriMood.HAPPY, respuesta.mood)
    }

    @Test
    fun identidadPropia() {
        val respuesta = CapriPersonality.respond("quién eres")

        assertTrue(respuesta.text.contains("Soy Capri"))
        assertEquals(CapriMood.NORMAL, respuesta.mood)
    }

    @Test
    fun desconocidoSeAsumeSinMentir() {
        val respuesta = CapriPersonality.respond("predicción del clima para mañana")

        // No finge capacidades que no tiene.
        assertEquals(CapriMood.THINKING, respuesta.mood)
    }

    @Test
    fun despedida() {
        val respuesta = CapriPersonality.respond("hasta luego")

        assertEquals(CapriMood.NORMAL, respuesta.mood)
    }

    @Test
    fun emocionesDetectadas() {
        assertEquals(CapriMood.ANGRY, CapriPersonality.respond("estoy enojado").mood)
        assertEquals(CapriMood.SURPRISED, CapriPersonality.respond("sorpréndeme").mood)
    }

    @Test
    fun empatiaAnteTristezaSinRespuestaGenerica() {
        val respuesta = CapriPersonality.respond("estoy triste")

        assertEquals(CapriMood.THINKING, respuesta.mood)
        assertTrue(respuesta.text.contains("cuéntame"))
        assertFalse(
            respuesta.text.contains("todavía no tengo inteligencia conectada")
        )
    }

    @Test
    fun empatiaAnteCansancioYMiedo() {
        assertEquals(CapriMood.THINKING, CapriPersonality.respond("estoy cansado").mood)
        assertEquals(CapriMood.THINKING, CapriPersonality.respond("tengo miedo").mood)
    }
}
