package com.capri.assistant

import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.voice.CapriVoiceEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executor

/**
 * Voz del chat (Etapa 9.9A): SOLO las respuestas reales de Capri se
 * leen en voz alta; los estados y notas internas jamás se verbalizan.
 *
 * Determinista: ejecutor directo y motor de voz falso.
 */
class CapriChatViewModelVoiceTest {

    /** Motor falso: solo registra los textos recibidos. */
    private class RecordingEngine : CapriVoiceEngine {
        val speakCalls = mutableListOf<String>()
        var stopCalls = 0
        var shutdownCalls = 0

        override fun initialize(onResult: (CapriVoiceEngine.Availability) -> Unit) {
            onResult(CapriVoiceEngine.Availability.AVAILABLE)
        }

        override fun speak(
            text: String,
            utteranceId: String,
            onDone: (String) -> Unit
        ): Boolean {
            speakCalls.add(text)
            return true
        }

        override fun stop() {
            stopCalls++
        }

        override fun shutdown() {
            shutdownCalls++
        }
    }

    private lateinit var engine: RecordingEngine
    private lateinit var viewModel: CapriChatViewModel

    @Before
    fun preparar() {
        limpiar()
        engine = RecordingEngine()
        viewModel = CapriChatViewModel(
            executor = Executor { it.run() },
            voiceEngineOverride = engine
        )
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
    fun soloSeLeeLaRespuestaRealDeCapri() {
        viewModel.voice.setEnabled(true)
        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertEquals(ChatAuthor.CAPRI, respuesta.author)

        // Una sola locución, con el TEXTO EXACTO de la respuesta.
        assertEquals(1, engine.speakCalls.size)
        assertEquals(respuesta.text, engine.speakCalls[0])
    }

    @Test
    fun elSaludoInicialNoSeLeeConLaVozDesactivada() {
        // La voz arranca desactivada: el saludo de inicio no se lee.
        assertTrue(viewModel.messages.isNotEmpty())
        assertTrue(engine.speakCalls.isEmpty())
    }

    @Test
    fun losEstadosYLasNotasInternasNoSeLeen() {
        viewModel.voice.setEnabled(true)
        viewModel.sendMessage("hola")
        val trasTurno = engine.speakCalls.size

        // Limpiar sesión publica una nota interna ("Contexto temporal
        // limpiado…") y actualiza el estado: ninguna de las dos cosas
        // se verbaliza.
        viewModel.clearSession()
        assertEquals(trasTurno, engine.speakCalls.size)

        // Ninguna locución coincide con textos de estado internos.
        val internos = listOf(
            "Sistemas en línea.",
            "Contexto de sesión limpiado.",
            viewModel.status.value
        )
        for (texto in engine.speakCalls) {
            assertFalse(internos.contains(texto))
        }
    }

    @Test
    fun stopDelChatInterrumpeLaVoz() {
        viewModel.voice.setEnabled(true)
        viewModel.sendMessage("hola")
        assertTrue(viewModel.voice.isSpeaking.value)

        viewModel.stopActions()

        assertTrue(engine.stopCalls >= 1)
        assertFalse(viewModel.voice.isSpeaking.value)
    }

    @Test
    fun unaRespuestaNuevaSustituyeLaLocucionAnterior() {
        viewModel.voice.setEnabled(true)
        viewModel.sendMessage("hola")
        viewModel.sendMessage("cuéntame más")

        // Cada respuesta locuta su texto y sustituye a la anterior.
        assertEquals(2, engine.speakCalls.size)
        assertTrue(engine.stopCalls >= 1)
        val ultima = viewModel.messages.last()
        assertEquals(ultima.text, engine.speakCalls[1])
    }

    @Test
    fun liberarElViewModelLiberaElMotorDeVoz() {
        viewModel.voice.setEnabled(true)
        viewModel.sendMessage("hola")

        // onCleared() es protected (ciclo de vida de ViewModel): se
        // invoca por reflexión, como haría el propio framework.
        val onCleared = CapriChatViewModel::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(viewModel)

        assertEquals(1, engine.shutdownCalls)
        assertFalse(viewModel.voice.enabled.value)
    }
}
