package com.capri.assistant

import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.ui.CapriPresentation
import com.capri.assistant.ui.CapriVisualMode
import com.capri.assistant.voice.CapriVoiceEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executor

/**
 * Estados visuales dinámicos del ciclo de conversación (9.9B-3):
 * pensamiento durante la espera, publicación con la expresión del
 * turno, señal de habla independiente, STOP y cancelaciones, y
 * protección ante eventos de generaciones obsoletas.
 *
 * Determinista: ejecutor con cola manual (sin hilos, sin sleeps) y
 * motor de voz falso. Cada paso se bombea a mano.
 */
class CapriVisualStateFlowTest {

    /** Motor falso: habla "para siempre" salvo STOP o fin explícito. */
    private class RecordingEngine : CapriVoiceEngine {
        var stopCalls = 0
        /** Última locución (utteranceId, callback de fin) capturada. */
        var ultimaLocucion: Pair<String, (String) -> Unit>? = null

        override fun initialize(onResult: (CapriVoiceEngine.Availability) -> Unit) {
            onResult(CapriVoiceEngine.Availability.AVAILABLE)
        }

        override fun speak(
            text: String,
            utteranceId: String,
            onDone: (String) -> Unit
        ): Boolean {
            ultimaLocucion = utteranceId to onDone
            return true
        }

        override fun stop() {
            stopCalls++
        }

        override fun shutdown() = Unit
    }

    /** Cola manual de tareas de generación (bombeo explícito). */
    private val cola = ArrayDeque<Runnable>()

    private lateinit var engine: RecordingEngine
    private lateinit var viewModel: CapriChatViewModel

    @Before
    fun preparar() {
        limpiar()
        engine = RecordingEngine()
        viewModel = CapriChatViewModel(
            executor = Executor { cola.add(it) },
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

    /** Ejecuta la siguiente tarea de generación pendiente. */
    private fun bombear() {
        cola.removeFirst().run()
    }

    private fun visual() = CapriPresentation.resolve(
        isSpeaking = viewModel.voice.isSpeaking.value,
        isWaiting = viewModel.isWaiting.value,
        emotion = viewModel.expression.value
    )

    @Test
    fun laEsperaMuestraThinkingHastaPublicarLaRespuesta() {
        val emocionInicial = viewModel.expression.value

        viewModel.sendMessage("hola")

        // Mientras isWaiting: avatar THINKING, sin tocar la emoción.
        assertTrue(viewModel.isWaiting.value)
        val durante = visual()
        assertEquals(CapriVisualMode.THINKING, durante.mode)
        assertEquals(CapriExpressionState.THINKING, durante.avatarExpression)
        assertEquals(emocionInicial, durante.emotion)
        assertTrue(durante.showWaitingIndicator)

        // Al publicar: la espera termina y se muestra la emoción.
        bombear()
        assertFalse(viewModel.isWaiting.value)
        val trasPublicar = visual()
        assertEquals(CapriVisualMode.EMOTION, trasPublicar.mode)
        assertEquals(viewModel.expression.value, trasPublicar.avatarExpression)
    }

    @Test
    fun laPublicacionRecuperaLaExpresionDelTurno() {
        viewModel.sendMessage("hola")
        bombear()

        val respuesta = viewModel.messages.last { it.author == ChatAuthor.CAPRI }
        // §2B: la expresión publicada es la del turno (turn.expression)
        // y el estado visual la muestra.
        assertEquals(respuesta.expression, viewModel.expression.value)
        val estado = visual()
        assertEquals(viewModel.expression.value, estado.avatarExpression)
        assertEquals(CapriVisualMode.EMOTION, estado.mode)
    }

    @Test
    fun stopDuranteGeneracionNoCambiaElEstadoVisual() {
        viewModel.sendMessage("hola")
        assertTrue(viewModel.isWaiting.value)
        val mensajesAntes = viewModel.messages.size
        val expresionAntes = viewModel.expression.value

        // STOP durante la generación: la solicitud se cancela.
        viewModel.stopActions()
        assertFalse(viewModel.isWaiting.value)
        assertEquals(CapriVisualMode.EMOTION, visual().mode)

        // La tarea cancelada "termina" después: evento antiguo, sin
        // ningún efecto sobre el estado visual actual.
        bombear()
        assertEquals(mensajesAntes, viewModel.messages.size)
        assertEquals(expresionAntes, viewModel.expression.value)
        assertFalse(viewModel.isWaiting.value)
        val estado = visual()
        assertEquals(CapriVisualMode.EMOTION, estado.mode)
        assertEquals(expresionAntes, estado.avatarExpression)
    }

    @Test
    fun unaSolicitudNuevaSustituyeLaAnteriorSinResiduosVisuales() {
        viewModel.sendMessage("primera")
        viewModel.sendMessage("segunda")

        // La tarea de la generación obsoleta termina sin publicar
        // (evento antiguo: ningún residuo en el estado visual).
        bombear()
        assertEquals(1, viewModel.messages.count { it.author == ChatAuthor.CAPRI })

        // Solo la generación vigente publica su respuesta.
        bombear()
        val respuestas = viewModel.messages.filter { it.author == ChatAuthor.CAPRI }
        assertEquals(2, respuestas.size) // saludo + respuesta vigente
        assertFalse(viewModel.isWaiting.value)
        // El estado visual refleja SOLO la generación vigente.
        val estado = visual()
        assertEquals(viewModel.expression.value, estado.avatarExpression)
        assertEquals(viewModel.messages.last().expression, viewModel.expression.value)
    }

    @Test
    fun laLocucionMuestraLaSenalDeHablaYStopLaRecupera() {
        // Ejecutor directo: la publicación ocurre en la llamada.
        val directo = CapriChatViewModel(
            executor = Executor { it.run() },
            voiceEngineOverride = engine
        )
        directo.voice.setEnabled(true)
        directo.sendMessage("hola")

        // Locución en curso: señal de habla SIN reemplazar la emoción.
        assertTrue(directo.voice.isSpeaking.value)
        val emocion = directo.expression.value
        val hablando = CapriPresentation.resolve(
            isSpeaking = true, isWaiting = false, emotion = emocion
        )
        assertEquals(CapriVisualMode.SPEAKING, hablando.mode)
        assertEquals(emocion, hablando.avatarExpression)
        assertEquals(emocion, hablando.emotion)
        assertTrue(hablando.showSpeakingIndicator)
        assertFalse(hablando.showWaitingIndicator)

        // STOP durante la locución: la voz se interrumpe y se
        // recupera el estado correcto (emoción, sin indicadores).
        directo.stopActions()
        assertFalse(directo.voice.isSpeaking.value)
        assertTrue(engine.stopCalls >= 1)
        val trasStop = CapriPresentation.resolve(
            isSpeaking = false, isWaiting = false,
            emotion = directo.expression.value
        )
        assertEquals(CapriVisualMode.EMOTION, trasStop.mode)
        assertEquals(directo.expression.value, trasStop.avatarExpression)
        assertFalse(trasStop.showSpeakingIndicator)
        assertFalse(trasStop.showWaitingIndicator)
    }

    @Test
    fun limpiarSesionReiniciaElEstadoVisual() {
        viewModel.sendMessage("hola")
        assertTrue(viewModel.isWaiting.value)

        viewModel.clearSession()
        assertFalse(viewModel.isWaiting.value)
        assertEquals(CapriExpressionState.NORMAL, viewModel.expression.value)

        // La generación en vuelo termina después: sin efecto visual.
        bombear()
        assertEquals(1, viewModel.messages.size)
        assertEquals(CapriExpressionState.NORMAL, viewModel.expression.value)
        val estado = visual()
        assertEquals(CapriVisualMode.EMOTION, estado.mode)
        assertEquals(CapriExpressionState.NORMAL, estado.avatarExpression)
    }

    // HALO VISUAL (9.9B-4): sincronizado exclusivamente con la voz.

    @Test
    fun stopDesvaneceElHaloDuranteLaLocucion() {
        val directo = CapriChatViewModel(
            executor = Executor { it.run() },
            voiceEngineOverride = engine
        )
        directo.voice.setEnabled(true)
        directo.sendMessage("hola")

        // Locución en curso: halo visible (solo con voice.isSpeaking).
        assertTrue(directo.voice.isSpeaking.value)
        assertTrue(
            CapriPresentation.haloSpec(
                isSpeaking = directo.voice.isSpeaking.value,
                animationsEnabled = true
            ).visible
        )

        // STOP: la voz cesa al instante y el halo desaparece; el
        // avatar queda en el estado visual de la emoción vigente.
        directo.stopActions()
        assertFalse(directo.voice.isSpeaking.value)
        assertFalse(
            CapriPresentation.haloSpec(
                isSpeaking = directo.voice.isSpeaking.value,
                animationsEnabled = true
            ).visible
        )
        val estado = CapriPresentation.resolve(
            isSpeaking = false,
            isWaiting = directo.isWaiting.value,
            emotion = directo.expression.value
        )
        assertEquals(CapriVisualMode.EMOTION, estado.mode)
        assertFalse(estado.showSpeakingIndicator)
    }

    @Test
    fun laFinalizacionNormalDeLaVozDevuelveElEstadoVisualAnterior() {
        val directo = CapriChatViewModel(
            executor = Executor { it.run() },
            voiceEngineOverride = engine
        )
        directo.voice.setEnabled(true)
        directo.sendMessage("hola")

        assertTrue(directo.voice.isSpeaking.value)
        val emocion = directo.expression.value
        val durante = CapriPresentation.resolve(true, false, emocion)
        assertEquals(CapriVisualMode.SPEAKING, durante.mode)
        assertTrue(
            CapriPresentation.haloSpec(
                isSpeaking = true, animationsEnabled = true
            ).visible
        )

        // Finalización NORMAL de la voz (callback de fin de locución,
        // sin STOP): se recupera el estado visual anterior y el halo
        // desaparece por completo.
        val (utteranceId, onDone) = engine.ultimaLocucion!!
        onDone(utteranceId)
        assertFalse(directo.voice.isSpeaking.value)
        val trasFinalizar = CapriPresentation.resolve(false, false, emocion)
        assertEquals(CapriVisualMode.EMOTION, trasFinalizar.mode)
        assertEquals(emocion, trasFinalizar.avatarExpression)
        assertFalse(
            CapriPresentation.haloSpec(
                isSpeaking = false, animationsEnabled = true
            ).visible
        )
    }
}
