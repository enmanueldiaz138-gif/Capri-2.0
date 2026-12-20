
package com.capri.assistant.conversation

import com.capri.assistant.learning.LearningSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Detección heurística de señales y filtros
 * de falsos positivos.
 */
class CapriConversationAnalysisTest {

    @Test
    fun preferenciaDetectada() {
        val obs = CapriConversationAnalysis.analyze("me gusta la música")

        assertNotNull(obs)
        assertEquals(ConversationSignal.PREFERENCE, obs!!.signal)
        assertEquals(ConversationContext.DIRECT, obs.context)
        assertEquals(70, obs.confidence)
        assertEquals(LearningSubject.USER, obs.subject)
    }

    @Test
    fun disgustoDetectado() {
        val obs = CapriConversationAnalysis.analyze("no me gusta el ruido")

        assertEquals(ConversationSignal.DISLIKE, obs!!.signal)
    }

    @Test
    fun interesDetectado() {
        val obs = CapriConversationAnalysis.analyze("quiero aprender japonés")

        assertEquals(ConversationSignal.INTEREST, obs!!.signal)
    }

    @Test
    fun cambioDetectadoConPrioridad() {
        // Contiene "no me gusta" (dislike) pero es un cambio.
        val obs = CapriConversationAnalysis.analyze("ya no me gusta el jazz")

        assertEquals(ConversationSignal.CHANGE, obs!!.signal)
        assertEquals(80, obs.confidence)
    }

    @Test
    fun molestiaEsDisgusto() {
        val obs = CapriConversationAnalysis.analyze("me molesta el spam")

        assertEquals(ConversationSignal.DISLIKE, obs!!.signal)
    }

    @Test
    fun preferenciaDeTercerosNoSeAtribuye() {
        assertNull(
            CapriConversationAnalysis.analyze("a mi hermano le gusta el rock")
        )
    }

    @Test
    fun escenarioHipoteticoNoSeAtribuye() {
        assertNull(
            CapriConversationAnalysis.analyze("imagina que me gusta el té")
        )
    }

    @Test
    fun preguntaNoSeInterpretaComoAfirmacion() {
        assertNull(
            CapriConversationAnalysis.analyze("¿te gusta el pop?")
        )
    }

    @Test
    fun pasadoNoEsPreferenciaActual() {
        assertNull(
            CapriConversationAnalysis.analyze("me gustaba el reggae")
        )
    }

    @Test
    fun fraseCitadaNoSeAtribuye() {
        assertNull(
            CapriConversationAnalysis.analyze("dice que \"me gusta el vino\" siempre")
        )
    }

    @Test
    fun citaCompletaSeIgnora() {
        assertNull(
            CapriConversationAnalysis.analyze("\"me gusta el vino\"")
        )
    }

    @Test
    fun incertidumbreReduceLaConfianza() {
        val obs = CapriConversationAnalysis.analyze("creo que me gusta el jazz")

        assertNotNull(obs)
        assertEquals(ConversationSignal.PREFERENCE, obs!!.signal)
        assertEquals(ConversationContext.UNCERTAIN, obs.context)
        assertEquals(25, obs.confidence)
    }

    @Test
    fun mensajeSinSenalDevuelveNulo() {
        assertNull(CapriConversationAnalysis.analyze("hola, ¿qué tal el día?"))
    }

    @Test
    fun mensajeVacioDevuelveNulo() {
        assertNull(CapriConversationAnalysis.analyze("   "))
    }
}
