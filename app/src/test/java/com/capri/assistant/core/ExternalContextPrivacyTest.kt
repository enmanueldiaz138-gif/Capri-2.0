
package com.capri.assistant.core

import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.FakeCapriAiClient
import com.capri.assistant.experience.ExperienceType
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.interests.InterestSource
import com.capri.assistant.learning.LearningSubject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Privacidad del contexto externo (corrección de la Etapa 4).
 *
 * El `AiRequest.context` que llega al cliente externo contiene
 * SOLO el contexto operativo seguro. Intereses, experiencias y
 * aprendizajes permanecen en el dispositivo: el consentimiento
 * para el aprendizaje local NO habilita su envío a Cloudflare ni
 * a Grok. La interfaz de consentimiento externo es de una etapa
 * posterior.
 */
class ExternalContextPrivacyTest {

    private lateinit var core: CapriCore
    private lateinit var fake: FakeCapriAiClient

    @Before
    fun preparar() {
        limpiar()
        fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        core = CapriCore(aiClient = fake)
    }

    @After
    fun limpiar() {
        com.capri.assistant.context.CapriContextManager.clear()
        com.capri.assistant.activity.CapriActivity.clearAll()
        com.capri.assistant.learning.CapriLearning.clearAll()
        com.capri.assistant.experience.CapriExperience.clearAll()
        CapriInterests.resetToInitial()
        com.capri.assistant.initiative.CapriInitiative.clearAll()
    }

    // ---------------------------------------------------------------
    // 1. Intereses: presentes localmente, ausentes del envío
    // ---------------------------------------------------------------

    @Test
    fun interesesPresentesLocalmentePeroAusentesDelContextoEnviado() {
        // Evidencia sobre un interés inicial (siempre presente en
        // el resumen local) y sobre uno nuevo del usuario.
        val interes = CapriInterests.registerEvidence(
            "Música", "Géneros musicales", "e1", InterestSource.CONVERSATION
        )
        assertNotNull(interes)
        assertNotNull(
            CapriInterests.registerEvidence(
                "Astronomía", "Estrellas y planetas", "e2", InterestSource.CONVERSATION
            )
        )

        core.generateReply("hola")

        // Presentes localmente: el módulo conserva los intereses y
        // el contexto personal (solo dispositivo) los lista.
        assertNotNull(CapriInterests.getInterest("Astronomía"))
        val local = core.buildPersonalContext()
        assertTrue(
            "El interés debe seguir existiendo en el dispositivo",
            local.contains("INTERESES ACTIVOS") && local.contains("Música")
        )

        // Ausentes del contexto enviado al motor externo.
        val enviado = fake.requests[0].context
        assertFalse(
            "Los intereses no pueden viajar al motor externo",
            enviado.contains("INTERESES ACTIVOS")
        )
        assertFalse(enviado.contains("Música"))
        assertFalse(enviado.contains("Astronomía"))
    }

    // ---------------------------------------------------------------
    // 2. Experiencias confirmadas: ausentes del envío
    // ---------------------------------------------------------------

    @Test
    fun experienciasConfirmadasAusentesDelContextoEnviado() {
        core.registerExperience("x1", "Un logro muy personal", ExperienceType.CONVERSATION)
        core.confirmExperience("x1")

        core.generateReply("hola")

        val local = core.buildPersonalContext()
        assertTrue(
            "La experiencia confirmada debe seguir en el dispositivo",
            local.contains("EXPERIENCIAS CONFIRMADAS") && local.contains("Un logro muy personal")
        )

        val enviado = fake.requests[0].context
        assertFalse(
            "Las experiencias no pueden viajar al motor externo",
            enviado.contains("EXPERIENCIAS CONFIRMADAS")
        )
        assertFalse(enviado.contains("Un logro muy personal"))
    }

    // ---------------------------------------------------------------
    // 3. Aprendizajes: ausentes del envío (consentimiento local ≠
    //    consentimiento externo)
    // ---------------------------------------------------------------

    @Test
    fun aprendizajesAusentesDelContextoEnviado() {
        core.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Le gusta el café",
            userConfirmed = true
        )

        core.generateReply("hola")

        val local = core.buildPersonalContext()
        assertTrue(
            "El aprendizaje debe seguir en el dispositivo",
            local.contains("APRENDIZAJES DEL USUARIO") && local.contains("Le gusta el café")
        )

        val enviado = fake.requests[0].context
        assertFalse(
            "Los aprendizajes no pueden viajar al motor externo",
            enviado.contains("APRENDIZAJES")
        )
        assertFalse(enviado.contains("Le gusta el café"))
    }

    @Test
    fun elConsentimientoDeAprendizajeLocalNoHabilitaElEnvioExterno() {
        // Aprendizaje CONFIRMADO por el usuario (consentimiento
        // de aprendizaje local): aún así no sale del dispositivo.
        val registro = core.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Dato confirmado por el usuario",
            userConfirmed = true
        )
        assertNotNull(registro)

        core.generateReply("hola")

        assertFalse(
            "Confirmar un aprendizaje local no autoriza enviarlo",
            fake.requests[0].context.contains("Dato confirmado por el usuario")
        )
    }

    // ---------------------------------------------------------------
    // 4. Contexto operativo seguro conservado
    // ---------------------------------------------------------------

    @Test
    fun elContextoOperativoSeguroSeConservaCompleto() {
        core.generateReply("hola")

        val enviado = fake.requests[0].context
        assertTrue(enviado.contains("IDENTIDAD:"))
        assertTrue(enviado.contains("PRINCIPIOS PROTEGIDOS:"))
        assertTrue(enviado.contains("RASGOS:"))
        assertTrue(enviado.contains("ESTILO:"))
        assertTrue(enviado.contains("REGLA DE PERSONALIDAD:"))
        assertTrue(enviado.contains("INTENCIÓN DETECTADA:"))
        assertTrue(enviado.contains("EXPRESIÓN VISUAL:"))
        assertTrue(enviado.contains("LÍMITES:"))
    }

    @Test
    fun elContextoEnviadoYElPersonalSonDisjuntos() {
        CapriInterests.registerEvidence(
            "Astronomía", "Estrellas y planetas", "e1", InterestSource.CONVERSATION
        )
        core.registerExperience("x1", "Un logro muy personal", ExperienceType.CONVERSATION)
        core.confirmExperience("x1")
        core.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Le gusta el café",
            userConfirmed = true
        )

        core.generateReply("hola")

        val enviado = fake.requests[0].context
        val personal = core.buildPersonalContext()
        assertTrue(personal.isNotBlank())
        for (linea in personal.lines().filter { it.isNotBlank() }) {
            assertFalse(
                "La línea personal '$linea' no puede aparecer en el envío",
                enviado.contains(linea)
            )
        }
    }

    // ---------------------------------------------------------------
    // 5. Fallback local intacto
    // ---------------------------------------------------------------

    @Test
    fun elFallbackLocalSigueFuncionandoSinContextoPersonal() {
        // Cliente cuyo primer (y único) resultado es un fallo de red.
        val propio = FakeCapriAiClient()
        propio.enqueue(AiResult.NetworkError)
        val coreLocal = CapriCore(aiClient = propio)

        val turno = coreLocal.generateReply("hola")

        assertNotNull(turno)
        assertTrue(turno!!.replyText.isNotBlank())
        assertEquals(com.capri.assistant.ai.CapriReplyOrigin.LOCAL_ENGINE, turno.origin)
    }

    // ---------------------------------------------------------------
    // 6. Origen de respuestas correctamente etiquetado
    // ---------------------------------------------------------------

    @Test
    fun elOrigenDeLasRespuestasSeEtiquetaCorrectamente() {
        val conMotor = core.generateReply("hola")
        assertEquals(com.capri.assistant.ai.CapriReplyOrigin.AI_ENGINE, conMotor!!.origin)

        fake.enqueue(AiResult.Timeout)
        val conFallback = core.generateReply("otra cosa")
        assertEquals(com.capri.assistant.ai.CapriReplyOrigin.LOCAL_ENGINE, conFallback!!.origin)
    }
}
