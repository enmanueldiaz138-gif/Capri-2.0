
package com.capri.assistant

import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.LearningSubject
import org.junit.After
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Estado de la sesión de conversación (ViewModel):
 * historial en memoria, sin persistencia permanente.
 */
class CapriChatViewModelTest {

    private lateinit var viewModel: CapriChatViewModel

    @Before
    fun preparar() {
        limpiar()
        // Ejecutor directo: comportamiento síncrono determinista.
        viewModel = CapriChatViewModel(executor = Executor { it.run() })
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

    @Test
    fun arrancaConUnSaludo() {
        assertEquals(1, viewModel.messages.size)
        assertEquals(ChatAuthor.CAPRI, viewModel.messages[0].author)
    }

    @Test
    fun enviarAniadeUsuarioYUnaSolaRespuesta() {
        viewModel.sendMessage("hola")

        assertEquals(3, viewModel.messages.size)
        assertEquals(ChatAuthor.USER, viewModel.messages[1].author)
        assertEquals("hola", viewModel.messages[1].text)
        assertEquals(ChatAuthor.CAPRI, viewModel.messages[2].author)

        // Una sola respuesta de Capri por turno.
        val respuestas = viewModel.messages.filter {
            it.author == ChatAuthor.CAPRI
        }
        assertEquals(2, respuestas.size) // saludo + respuesta
    }

    @Test
    fun enviarActualizaExpresionYEstado() {
        viewModel.sendMessage("estoy enojado")

        assertNotNull(viewModel.messages[2].expression)
        assertEquals(viewModel.messages[2].expression, viewModel.expression.value)
        assertTrue(viewModel.status.value.contains("Intención detectada"))
    }

    @Test
    fun mensajeVacioNoProduceNada() {
        viewModel.sendMessage("   ")

        assertEquals(1, viewModel.messages.size)
    }

    @Test
    fun respuestasDistinguenSuOrigen() {
        viewModel.sendMessage("hola")

        // El mensaje del usuario no tiene origen de motor...
        assertNull(viewModel.messages[1].origin)

        // ...y la respuesta de Capri indica su origen real.
        // Sin motor inyectado: siempre motor local.
        assertEquals(
            com.capri.assistant.ai.CapriReplyOrigin.LOCAL_ENGINE,
            viewModel.messages[2].origin
        )
    }

    @Test
    fun limpiarSesionConservaAprendizajesEIntereses() {
        // Un aprendizaje y un interés existentes antes de limpiar.
        coreRegistrarAprendizaje()
        CapriInterests.registerEvidence(
            "Ajedrez", "Juego de estrategia", "e1",
            com.capri.assistant.interests.InterestSource.CONVERSATION
        )

        viewModel.sendMessage("hola")
        viewModel.clearSession()

        // El historial visible se reinicia...
        assertEquals(1, viewModel.messages.size)
        assertTrue(
            viewModel.messages[0].text.contains("Contexto temporal limpiado")
        )

        // ...pero los aprendizajes e intereses se conservan.
        assertEquals(1, CapriLearning.getAll().size)
        assertNotNull(CapriInterests.getInterest("Ajedrez"))
    }

    @Test
    fun detenerAccionesSoloCancelaPendientes() {
        viewModel.core.createActivityTask("a", "Pendiente")
        viewModel.core.createActivityTask("b", "Pendiente")

        viewModel.stopActions()

        assertEquals(2, viewModel.core.getActivityTaskCount())
        assertTrue(viewModel.status.value.contains("cancelada"))
    }

    private fun coreRegistrarAprendizaje() {
        val registrado = viewModel.core.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Le gusta el café",
            userConfirmed = true
        )
        assertNotNull(registrado)
    }
}
