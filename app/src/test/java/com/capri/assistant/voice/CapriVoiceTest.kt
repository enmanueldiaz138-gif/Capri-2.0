package com.capri.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Controlador de voz de Capri (Etapa 9.9A).
 *
 * Determinista: motor falso cuyos callbacks controla el test. Sin
 * hilos, sin esperas, sin sleeps.
 */
class CapriVoiceTest {

    /** Motor falso: registra llamadas y permite terminar locuciones. */
    private class FakeEngine : CapriVoiceEngine {
        val speakCalls = mutableListOf<Triple<String, String, (String) -> Unit>>()
        var stopCalls = 0
        var shutdownCalls = 0
        var initCalls = 0
        var availability: CapriVoiceEngine.Availability =
            CapriVoiceEngine.Availability.AVAILABLE

        override fun initialize(onResult: (CapriVoiceEngine.Availability) -> Unit) {
            initCalls++
            onResult(availability)
        }

        override fun speak(
            text: String,
            utteranceId: String,
            onDone: (String) -> Unit
        ): Boolean {
            speakCalls.add(Triple(text, utteranceId, onDone))
            return true
        }

        override fun stop() {
            stopCalls++
        }

        override fun shutdown() {
            shutdownCalls++
        }

        /** Simula el fin de la locución pendiente. */
        fun terminarLocucionActual() {
            val ultima = speakCalls.lastOrNull() ?: return
            ultima.third(ultima.second)
        }
    }

    @Test
    fun laVozArrancaDesactivada() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)

        assertFalse(voice.enabled.value)
        voice.speak("hola", "m1")

        assertTrue(engine.speakCalls.isEmpty())
    }

    @Test
    fun activarYDesactivarControlanElMotor() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)

        voice.setEnabled(true)
        assertTrue(voice.enabled.value)
        assertEquals(1, engine.initCalls)

        voice.speak("hola", "m1")
        assertEquals(1, engine.speakCalls.size)

        voice.setEnabled(false)
        assertFalse(voice.enabled.value)
        assertTrue(engine.stopCalls >= 1)

        voice.speak("adiós", "m2")
        assertEquals(1, engine.speakCalls.size)
    }

    @Test
    fun leeLaRespuestaIndicadaUnaVezYActualizaElIndicador() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)

        voice.speak("texto exacto de la respuesta", "m1")

        assertEquals(1, engine.speakCalls.size)
        assertEquals("texto exacto de la respuesta", engine.speakCalls[0].first)
        assertTrue(voice.isSpeaking.value)

        engine.terminarLocucionActual()
        assertFalse(voice.isSpeaking.value)
    }

    @Test
    fun stopDuranteLaLocucionInterrumpeDeInmediato() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)
        voice.speak("locución larga", "m1")
        assertTrue(voice.isSpeaking.value)
        val paradasTrasLocutar = engine.stopCalls

        voice.stop()

        // STOP detiene la locución en curso de inmediato.
        assertEquals(paradasTrasLocutar + 1, engine.stopCalls)
        assertFalse(voice.isSpeaking.value)

        // Un fin tardío de la locución cancelada no altera el estado.
        engine.terminarLocucionActual()
        assertFalse(voice.isSpeaking.value)
    }

    @Test
    fun unaRespuestaNuevaSustituyeLaLocucionAnterior() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)

        voice.speak("respuesta antigua", "m1")
        val callbackAntiguo = engine.speakCalls[0].third
        val idAntiguo = engine.speakCalls[0].second
        val paradasTrasPrimera = engine.stopCalls

        voice.speak("respuesta nueva", "m2")

        // La sustitución detiene la locución anterior.
        assertEquals(paradasTrasPrimera + 1, engine.stopCalls)
        assertEquals(2, engine.speakCalls.size)
        assertEquals("respuesta nueva", engine.speakCalls[1].first)
        assertTrue(voice.isSpeaking.value)

        // El fin tardío de la ANTIGUA no apaga la indicación de la nueva.
        callbackAntiguo(idAntiguo)
        assertTrue(voice.isSpeaking.value)

        // El fin de la NUEVA sí la apaga.
        engine.terminarLocucionActual()
        assertFalse(voice.isSpeaking.value)
    }

    @Test
    fun sinVozCompatibleSeQuedaEnSilencioYConAviso() {
        for (disponibilidad in listOf(
            CapriVoiceEngine.Availability.UNAVAILABLE,
            CapriVoiceEngine.Availability.ONLY_NETWORK_VOICES
        )) {
            val engine = FakeEngine()
            engine.availability = disponibilidad
            val voice = CapriVoice(engine)

            voice.setEnabled(true)

            assertFalse(voice.enabled.value)
            assertNotNull(voice.warning.value)

            voice.speak("esto no debe leerse", "m1")
            assertTrue(engine.speakCalls.isEmpty())
        }
    }

    @Test
    fun sinLocucionesDuplicadas() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)

        voice.speak("respuesta", "m1")
        voice.speak("respuesta", "m1")

        assertEquals(1, engine.speakCalls.size)
    }

    @Test
    fun textoEnBlancoNoSeLee() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)

        voice.speak("   ", "m1")
        voice.speak("", "m2")

        assertTrue(engine.speakCalls.isEmpty())
    }

    @Test
    fun liberarRecursosDetieneYCierraElMotor() {
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)
        voice.speak("locución", "m1")

        voice.release()

        assertEquals(1, engine.shutdownCalls)
        assertTrue(engine.stopCalls >= 1)
        assertFalse(voice.isSpeaking.value)
        assertFalse(voice.enabled.value)
    }

    @Test
    fun stopConcurrentEConFinalizacionTtsTerminaSinBloqueo() {
        // STOP concurrente con la finalización natural de la locución
        // (Etapa 9.9A-F): ambos caminos terminan y el estado final es
        // «no hablando», sin importar el orden.
        val engine = FakeEngine()
        val voice = CapriVoice(engine)
        voice.setEnabled(true)
        voice.speak("locución", "m1")

        val barrera = java.util.concurrent.CyclicBarrier(2)
        val fin = java.util.concurrent.CountDownLatch(2)
        val hiloStop = Thread {
            barrera.await()
            voice.stop()
            fin.countDown()
        }
        val hiloFin = Thread {
            barrera.await()
            engine.terminarLocucionActual()
            fin.countDown()
        }
        hiloStop.start()
        hiloFin.start()

        assertTrue(
            "STOP y finalización no terminaron: posible bloqueo",
            fin.await(5, java.util.concurrent.TimeUnit.SECONDS)
        )
        hiloStop.join(1000)
        hiloFin.join(1000)
        assertFalse(hiloStop.isAlive)
        assertFalse(hiloFin.isAlive)
        assertFalse(voice.isSpeaking.value)
    }
}
