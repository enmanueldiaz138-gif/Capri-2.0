package com.capri.assistant.voice

import androidx.compose.runtime.mutableStateOf
import java.util.concurrent.atomic.AtomicLong

/**
 * CONTROLADOR DE VOZ DE CAPRI (Etapa 9.9A).
 *
 * Coordina el motor de voz sin tocar el motor conversacional: el
 * texto que locuta es SIEMPRE una copia de la respuesta ya
 * publicada; jamás modifica textos, identidad, personalidad ni
 * historial.
 *
 * CONTROLES:
 *  - Voz DESACTIVADA por defecto ([enabled] arranca en false).
 *  - Locuta SOLO lo que el ViewModel le pasa en el embudo de
 *    respuestas reales (los estados y notas internas nunca llegan).
 *  - Antiduplicado: una misma clave (id de mensaje) no se lee dos
 *    veces.
 *  - Sustitución: una locución nueva detiene y sustituye a la
 *    anterior; las locuciones obsoletas jamás cambian el estado.
 *  - STOP: interrumpe inmediatamente y anula lo pendiente.
 *  - Sin voz española local: silencio + aviso único ([warning]).
 */
class CapriVoice(private val engine: CapriVoiceEngine) {

    /** Voz activada por el usuario (inicialmente DESACTIVADA). */
    val enabled = mutableStateOf(false)

    /** Indicador visual: CAPRI está hablando. */
    val isSpeaking = mutableStateOf(false)

    /** Aviso único para la interfaz (p. ej. voz no disponible). */
    val warning = mutableStateOf<String?>(null)

    /** Generación monótona: invalida locuciones obsoletas. */
    private val generation = AtomicLong(0L)

    private var lastSpokenKey: String? = null
    private var requested = false
    private var initialized = false
    private var availability: CapriVoiceEngine.Availability? = null

    private val lock = Any()

    /** Activa o desactiva la voz. La activación es asíncrona. */
    fun setEnabled(on: Boolean) {
        synchronized(lock) {
            requested = on
            if (!on) {
                enabled.value = false
                stopInternal()
                return
            }
            if (enabled.value) return
            val known = availability
            if (known != null) {
                applyAvailability(known)
                return
            }
            if (initialized) return
            initialized = true
            engine.initialize { result ->
                synchronized(lock) {
                    availability = result
                    applyAvailability(result)
                }
            }
        }
    }

    /** Debe llamarse con el lock tomado. */
    private fun applyAvailability(result: CapriVoiceEngine.Availability) {
        if (result == CapriVoiceEngine.Availability.AVAILABLE && requested) {
            enabled.value = true
        } else {
            enabled.value = false
            if (result != CapriVoiceEngine.Availability.AVAILABLE && requested) {
                warning.value = when (result) {
                    CapriVoiceEngine.Availability.ONLY_NETWORK_VOICES ->
                        "Voz no disponible: solo hay voces que requieren " +
                            "conexión y CAPRI usa únicamente voces locales."
                    else ->
                        "Voz no disponible: se necesita una voz española " +
                            "local en el dispositivo."
                }
            }
        }
    }

    /**
     * Locuta [text] (una respuesta real de CAPRI) identificada por
     * [key] (el id del mensaje). Sustituye cualquier locución
     * anterior. No-op si la voz está desactivada, el texto está en
     * blanco o [key] ya fue locutada.
     */
    fun speak(text: String, key: String) {
        synchronized(lock) {
            if (!enabled.value || text.isBlank()) return
            if (key == lastSpokenKey) return

            val gen = generation.incrementAndGet()
            val id = "capri-voice-$gen"

            // Sustitución: la locución nueva detiene la anterior.
            engine.stop()
            val started = engine.speak(text, id) { finishedId ->
                synchronized(lock) {
                    if (finishedId == id && gen == generation.get()) {
                        isSpeaking.value = false
                    }
                }
            }
            if (started) {
                lastSpokenKey = key
                isSpeaking.value = true
            }
        }
    }

    /** STOP: interrumpe inmediatamente y anula lo pendiente. */
    fun stop() {
        synchronized(lock) {
            stopInternal()
        }
    }

    private fun stopInternal() {
        generation.incrementAndGet()
        engine.stop()
        isSpeaking.value = false
    }

    /** Liberación de recursos (p. ej. onCleared). Idempotente. */
    fun release() {
        synchronized(lock) {
            stopInternal()
            engine.shutdown()
            enabled.value = false
        }
    }
}
