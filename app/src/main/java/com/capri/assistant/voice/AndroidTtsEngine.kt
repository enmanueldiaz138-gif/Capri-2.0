package com.capri.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Implementación REAL del motor de voz con el `TextToSpeech` del
 * dispositivo (Etapa 9.9A).
 *
 * REGLAS:
 *  - SOLO voces locales: una voz con `isNetworkConnectionRequired`
 *    jamás se selecciona (si solo existen esas, el motor reporta
 *    [CapriVoiceEngine.Availability.ONLY_NETWORK_VOICES] y no se
 *    locuta nada).
 *  - SOLO español: se prefiere la variante del idioma del sistema
 *    cuando es española; en otro caso, cualquier voz española local.
 *    NUNCA se cambia automáticamente a otro idioma: sin voz
 *    española local no hay locución.
 *  - Sin permisos Android: el TTS del sistema no requiere permisos.
 *  - Sin servicios externos: esta clase solo llama a la API local.
 */
class AndroidTtsEngine(context: Context) : CapriVoiceEngine {

    private val appContext: Context = context.applicationContext

    private var tts: TextToSpeech? = null
    private var chosenVoice: android.speech.tts.Voice? = null

    /** Ranura del callback de fin de locución (D-1: invoca FUERA de su bloqueo). */
    private val slot = DoneCallbackSlot()

    private var released = false

    override fun initialize(onResult: (CapriVoiceEngine.Availability) -> Unit) {
        if (released) {
            onResult(CapriVoiceEngine.Availability.UNAVAILABLE)
            return
        }
        if (tts != null) {
            onResult(availability())
            return
        }
        var answered = false
        tts = TextToSpeech(appContext) { status ->
            if (answered) return@TextToSpeech
            answered = true
            val motor = tts
            if (status != TextToSpeech.SUCCESS || motor == null || released) {
                onResult(CapriVoiceEngine.Availability.UNAVAILABLE)
                return@TextToSpeech
            }
            motor.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    val id = utteranceId ?: return
                    // La ranura captura bajo SU bloqueo y invoca el
                    // callback FUERA de él (corrección D-1): sin
                    // inversión de orden con el controlador de voz.
                    slot.complete(id)
                }

                override fun onError(utteranceId: String?) {
                    onDone(utteranceId)
                }
            })
            onResult(availability())
        }
    }

    /**
     * Selecciona una voz española LOCAL (sin red). Preferencia: la
     * variante del idioma del sistema si es española; si no,
     * cualquier voz española local.
     */
    private fun availability(): CapriVoiceEngine.Availability {
        val motor = tts ?: return CapriVoiceEngine.Availability.UNAVAILABLE
        val voces = try {
            motor.voices
        } catch (_: Exception) {
            null
        }
        if (voces.isNullOrEmpty()) {
            // Sin información de voces no se puede GARANTIZAR que la
            // voz sea local: se prefiere el silencio (fail-closed).
            return CapriVoiceEngine.Availability.UNAVAILABLE
        }
        val españolas = voces.filter { it.locale?.language == "es" }
        val locales = españolas.filter { !it.isNetworkConnectionRequired }
        if (locales.isEmpty()) {
            return if (españolas.isEmpty()) {
                CapriVoiceEngine.Availability.UNAVAILABLE
            } else {
                CapriVoiceEngine.Availability.ONLY_NETWORK_VOICES
            }
        }
        val defecto = Locale.getDefault()
        val elegida = if (defecto.language == "es") {
            locales.firstOrNull { it.locale == defecto } ?: locales.first()
        } else {
            locales.first()
        }
        return try {
            motor.voice = elegida
            chosenVoice = elegida
            CapriVoiceEngine.Availability.AVAILABLE
        } catch (_: Exception) {
            CapriVoiceEngine.Availability.UNAVAILABLE
        }
    }

    override fun speak(
        text: String,
        utteranceId: String,
        onDone: (String) -> Unit
    ): Boolean {
        val motor = tts ?: return false
        if (chosenVoice == null && availability() != CapriVoiceEngine.Availability.AVAILABLE) {
            return false
        }
        return solicitarLocucion(slot, utteranceId, onDone, TextToSpeech.SUCCESS) {
            motor.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    override fun stop() {
        try {
            tts?.stop()
        } catch (_: Exception) {
            // El STOP debe ser inmediato e infalible para el llamador.
        }
    }

    override fun shutdown() {
        released = true
        stop()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
            // La liberación debe ser infalible para el llamador.
        }
        tts = null
        chosenVoice = null
        // Tras la liberación no se invoca ningún callback más.
        slot.clear()
    }
}

/**
 * SOLICITUD DE LOCUCIÓN (O-1).
 *
 * Registra el callback de [utteranceId] en [slot], ejecuta
 * [solicitud] y, si el código devuelto no es [codigoExitoso],
 * retira SELECTIVAMENTE el callback de esa locución sin invocarlo:
 * nunca queda retenido ni se toca el de una locución posterior. Una
 * excepción de [solicitud] hace lo mismo. No añade monitores: la
 * única exclusión es la de [DoneCallbackSlot].
 */
internal fun solicitarLocucion(
    slot: DoneCallbackSlot,
    utteranceId: String,
    onDone: (String) -> Unit,
    codigoExitoso: Int,
    solicitud: () -> Int
): Boolean {
    slot.register(utteranceId, onDone)
    val code = try {
        solicitud()
    } catch (_: Exception) {
        slot.clear(utteranceId)
        return false
    }
    if (code != codigoExitoso) {
        slot.clear(utteranceId)
        return false
    }
    return true
}
