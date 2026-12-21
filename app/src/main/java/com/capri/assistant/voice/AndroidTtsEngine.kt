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

    /** Callback de fin de la locución vigente (una sola). */
    private var doneCallback: ((String) -> Unit)? = null
    private var doneId: String? = null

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
                    synchronized(this@AndroidTtsEngine) {
                        if (id == doneId) {
                            val callback = doneCallback
                            doneCallback = null
                            doneId = null
                            callback?.invoke(id)
                        }
                    }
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
        return try {
            synchronized(this) {
                doneCallback = onDone
                doneId = utteranceId
            }
            val code = motor.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            code == TextToSpeech.SUCCESS
        } catch (_: Exception) {
            synchronized(this) {
                doneCallback = null
                doneId = null
            }
            false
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
        synchronized(this) {
            doneCallback = null
            doneId = null
        }
    }
}
