
package com.capri.assistant.core

import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.activity.CapriTaskStatus
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.experience.ExperienceType
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.LearningSubject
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
 * Núcleo de coordinación: prioridades, análisis
 * de mensajes, expresiones y STOP.
 */
class CapriCoreTest {

    private val core = CapriCore()

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriContextManager.clear()
        CapriActivity.clearAll()
        CapriLearning.clearAll()
        CapriExperience.clearAll()
        CapriInterests.resetToInitial()
        CapriInitiative.clearAll()
    }

    // COORDINACIÓN DE TAREAS

    @Test
    fun tareaDeUsuarioPausaLaSecundaria() {
        val decision = core.coordinate(
            incoming = CapriTaskRequest(CapriTaskType.USER_INTERACTION, importance = 5),
            background = CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH, importance = 5)
        )

        assertTrue(decision.handleIncomingTask)
        assertTrue(decision.pauseBackgroundTask)
    }

    @Test
    fun tareaNoPausableNoSePausa() {
        val decision = core.coordinate(
            incoming = CapriTaskRequest(CapriTaskType.USER_INTERACTION),
            background = CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH, canPause = false)
        )

        assertTrue(decision.handleIncomingTask)
        assertFalse(decision.pauseBackgroundTask)
    }

    @Test
    fun sinTareaSecundariaNoHayQueCoordinar() {
        val decision = core.coordinate(
            incoming = CapriTaskRequest(CapriTaskType.USER_INTERACTION),
            background = null
        )

        assertTrue(decision.handleIncomingTask)
        assertFalse(decision.pauseBackgroundTask)
    }

    @Test
    fun prioridadMenorNoInterrumpe() {
        val decision = core.coordinate(
            incoming = CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH, importance = 0),
            background = CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH, importance = 10)
        )

        assertFalse(decision.pauseBackgroundTask)
    }

    @Test
    fun coordinarYAplicarPausaReal() {
        core.createActivityTask("t1", "Tarea secundaria")
        core.startActivityTask("t1")

        val decision = core.coordinateAndApply(
            incoming = CapriTaskRequest(CapriTaskType.USER_INTERACTION),
            background = CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH),
            backgroundTaskId = "t1"
        )

        assertTrue(decision.pauseApplied)
        assertEquals(CapriTaskStatus.PAUSED, core.getActivityTask("t1")!!.status)
    }

    @Test
    fun idInvalidoEnCoordinacion() {
        val enBlanco = core.coordinateAndApply(
            CapriTaskRequest(CapriTaskType.USER_INTERACTION),
            CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH),
            backgroundTaskId = " "
        )
        assertFalse(enBlanco.pauseApplied)

        val inexistente = core.coordinateAndApply(
            CapriTaskRequest(CapriTaskType.USER_INTERACTION),
            CapriTaskRequest(CapriTaskType.BACKGROUND_RESEARCH),
            backgroundTaskId = "nope"
        )
        assertFalse(inexistente.pauseApplied)
    }

    // ANÁLISIS Y EXPRESIÓN

    @Test
    fun mensajeEnBlancoNoProduceResultado() {
        assertNull(core.processIncomingMessage("   "))
        assertNull(core.processIncomingMessage("hola", messageId = " "))
    }

    @Test
    fun saludoProduceExpresionFeliz() {
        val result = core.processIncomingMessage("hola")

        assertNotNull(result)
        assertEquals(CapriExpressionState.HAPPY, result!!.expression)
        assertEquals(CapriIntent.CONVERSATION, result.reasoning.intent)
    }

    @Test
    fun tristezaProduceExpresionPensativa() {
        val result = core.processIncomingMessage("estoy triste")

        assertEquals(CapriExpressionState.THINKING, result!!.expression)
    }

    @Test
    fun sorpresaDetectada() {
        val result = core.processIncomingMessage("sorprendeme")

        assertEquals(CapriExpressionState.SURPRISED, result!!.expression)
    }

    @Test
    fun investigacionProduceExpresionPensativa() {
        val result = core.processIncomingMessage("investiga sobre marte")

        assertEquals(CapriIntent.RESEARCH, result!!.reasoning.intent)
        assertEquals(CapriExpressionState.THINKING, result.expression)
        assertTrue(result.reasoning.requiresInvestigation)
    }

    @Test
    fun elMensajeQuedaEnElContextoTemporal() {
        core.processIncomingMessage("hola", messageId = "m1", importance = 9)

        val entradas = core.getContext()
        assertEquals(1, entradas.size)
        assertEquals("m1", entradas[0].id)
    }

    // CONTEXTO OPERATIVO

    @Test
    fun contextoOperativoIncluyeIdentidadYLimites() {
        val result = core.processIncomingMessage("hola")!!
        val contexto = core.buildAssistantContext(result)

        assertTrue(contexto.contains("IDENTIDAD:"))
        assertTrue(contexto.contains("PRINCIPIOS PROTEGIDOS:"))
        assertTrue(contexto.contains("no inventes recuerdos ni experiencias"))
    }

    // EXPERIENCIAS Y CONFIRMACIÓN EXPLÍCITA

    @Test
    fun experienciaNoNaceConfirmada() {
        val entry = core.registerExperience("x1", "desc", ExperienceType.CONVERSATION)

        assertNotNull(entry)
        assertFalse(entry!!.confirmed)

        core.confirmExperience("x1")
        assertTrue(core.getExperience("x1")!!.confirmed)
    }

    // STOP Y ACCIONES

    @Test
    fun stopCancelaAccionesPendientes() {
        core.createActivityTask("a", "En ejecución")
        core.createActivityTask("b", "Pendiente")
        core.startActivityTask("a")

        val canceladas = core.stopPendingActions()

        assertEquals(1, canceladas)
        assertEquals(CapriTaskStatus.RUNNING, core.getActivityTask("a")!!.status)
        assertEquals(CapriTaskStatus.CANCELLED, core.getActivityTask("b")!!.status)
    }

    @Test
    fun cancelacionExplicitaDeTarea() {
        core.createActivityTask("a", "Pendiente")

        assertNotNull(core.cancelActivityTask("a"))
        assertEquals(CapriTaskStatus.CANCELLED, core.getActivityTask("a")!!.status)
    }

    @Test
    fun autorizacionDeAccionesValidada() {
        assertFalse(core.authorizeAction(false, involvesPrivateData = false, userAuthorized = true))
        assertFalse(core.authorizeAction(true, involvesPrivateData = true, userAuthorized = false))
        assertTrue(core.authorizeAction(true, involvesPrivateData = true, userAuthorized = true))
    }

    @Test
    fun aprendizajeDirectoExigeConsentimiento() {
        assertNull(
            core.registerLearningObservation(
                "l1", "e1", LearningSubject.USER, "Observación",
                userConfirmed = false
            )
        )
        assertNotNull(
            core.registerLearningObservation(
                "l1", "e1", LearningSubject.USER, "Observación",
                userConfirmed = true
            )
        )
    }

    @Test
    fun actualizacionDeTareaPorIdConservaDatos() {
        core.createActivityTask("t1", "Descripción original", importance = 8)

        val actualizada = core.updateActivityTask("t1", CapriTaskStatus.RUNNING)

        assertNotNull(actualizada)
        assertEquals("Descripción original", actualizada!!.description)
        assertEquals(8, actualizada.importance)
    }
}
