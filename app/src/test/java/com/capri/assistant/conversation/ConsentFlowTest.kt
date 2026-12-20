
package com.capri.assistant.conversation

import com.capri.assistant.core.CapriCore
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.LearningStatus
import com.capri.assistant.learning.LearningSubject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Consentimiento y privacidad.
 *
 * El análisis de un mensaje NUNCA equivale a consentimiento.
 * La confirmación debe ser una acción explícita y verificable.
 */
class ConsentFlowTest {

    private val core = CapriCore()

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriLearning.clearAll()
    }

    private fun observacionDirecta(): ConversationObservation {
        val obs = CapriConversationalIntelligence.analyzeMessage("me gusta la música")
        assertNotNull("El análisis debería detectar la preferencia", obs)
        return obs!!
    }

    @Test
    fun analizarNoEsConsentimiento() {
        val obs = observacionDirecta()

        val entry = CapriConversationalIntelligence.registerConfirmedObservation(
            id = "l1", evidenceId = "e1", observation = obs,
            userConfirmed = false
        )

        assertNull(entry)
        assertTrue(CapriLearning.getAll().isEmpty())
    }

    @Test
    fun confirmacionExplicitaSiRegistra() {
        val entry = CapriConversationalIntelligence.registerConfirmedObservation(
            id = "l1", evidenceId = "e1", observation = observacionDirecta(),
            userConfirmed = true
        )

        assertNotNull(entry)
        assertEquals(LearningSubject.USER, entry!!.subject)
        assertEquals(LearningStatus.HYPOTHESIS, entry.status)
    }

    @Test
    fun observacionInciertaNuncaSeRegistra() {
        val obs = CapriConversationalIntelligence.analyzeMessage("creo que me gusta el jazz")
        assertNotNull(obs)

        assertFalse(CapriConversationalIntelligence.canRegisterObservation(obs!!))

        assertNull(
            CapriConversationalIntelligence.registerConfirmedObservation(
                id = "l1", evidenceId = "e1", observation = obs,
                userConfirmed = true
            )
        )
    }

    @Test
    fun datosPrivadosNecesitanAutorizacion() {
        val obs = observacionDirecta()

        assertNull(
            CapriConversationalIntelligence.registerConfirmedObservation(
                id = "l1", evidenceId = "e1", observation = obs,
                containsPrivateData = true, authorized = false,
                userConfirmed = true
            )
        )

        assertNotNull(
            CapriConversationalIntelligence.registerConfirmedObservation(
                id = "l1", evidenceId = "e1", observation = obs,
                containsPrivateData = true, authorized = true,
                userConfirmed = true
            )
        )
    }

    @Test
    fun identificadoresEnBlancoSeRechazan() {
        assertNull(
            CapriConversationalIntelligence.registerConfirmedObservation(
                id = " ", evidenceId = "e1", observation = observacionDirecta(),
                userConfirmed = true
            )
        )
        assertNull(
            CapriConversationalIntelligence.registerConfirmedObservation(
                id = "l1", evidenceId = "", observation = observacionDirecta(),
                userConfirmed = true
            )
        )
    }

    @Test
    fun elRechazoDelUsuarioSeRespeta() {
        CapriConversationalIntelligence.registerConfirmedObservation(
            id = "l1", evidenceId = "e1", observation = observacionDirecta(),
            userConfirmed = true
        )

        assertTrue(CapriConversationalIntelligence.rejectLearning("l1", LearningSubject.USER))

        // La entrada rechazada no se reactiva con nueva evidencia.
        val nueva = CapriConversationalIntelligence.analyzeMessage("me gusta el té")
        assertNull(
            CapriConversationalIntelligence.registerConfirmedObservation(
                id = "l1", evidenceId = "e2", observation = nueva!!,
                userConfirmed = true
            )
        )
    }

    @Test
    fun elNucleoTambienExigeConsentimiento() {
        assertNull(
            core.registerLearningObservation(
                id = "l1", evidenceId = "e1",
                subject = LearningSubject.USER,
                observation = "Le gusta el café",
                userConfirmed = false
            )
        )

        assertNotNull(
            core.registerLearningObservation(
                id = "l1", evidenceId = "e1",
                subject = LearningSubject.USER,
                observation = "Le gusta el café",
                userConfirmed = true
            )
        )
    }

    @Test
    fun unaHipotesisNuncaSePresentaComoConfirmada() {
        core.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Le gusta el café",
            userConfirmed = true
        )

        val result = core.processIncomingMessage("hola")!!
        // El bloque de aprendizajes vive en el contexto personal,
        // que NUNCA se envía al motor externo.
        val contexto = core.buildPersonalContext()

        assertTrue(
            "El contexto debe marcar el nivel de evidencia",
            contexto.contains("[HYPOTHESIS]")
        )
        assertFalse(
            "Una hipótesis no puede etiquetarse como confirmada",
            contexto.contains("APRENDIZAJES CONFIRMADOS DEL USUARIO")
        )
        assertFalse(
            "Los aprendizajes no viajan al motor externo",
            core.buildAssistantContext(result).contains("APRENDIZAJES")
        )
    }
}
