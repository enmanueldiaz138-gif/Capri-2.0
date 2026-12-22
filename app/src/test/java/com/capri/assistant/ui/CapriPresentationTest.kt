package com.capri.assistant.ui

import com.capri.assistant.expression.CapriExpressionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Derivación de presentación (Etapas 9.9B-1 y 9.9B-2).
 *
 * Determinista: sin hilos ni temporizaciones.
 */
class CapriPresentationTest {

    @Test
    fun lasSeisExpresionesTienenEtiquetaPropiaEnEspanol() {
        val etiquetas = CapriExpressionState.entries
            .map { CapriPresentation.expressionLabel(it) }

        assertEquals(6, etiquetas.size)
        // Cada expresión tiene su propia etiqueta (sinónimos o
        // recursos compartidos indicarían un error de traducción).
        assertEquals(6, etiquetas.toSet().size)
        assertTrue(etiquetas.all { it != 0 })
    }

    @Test
    fun conAnimacionesLaTransicionDelAvatarDuraEntre200y300ms() {
        val ms = CapriPresentation.avatarCrossfadeMillis(animationsEnabled = true)
        assertTrue("duración inesperada: $ms", ms in 200..300)
    }

    @Test
    fun sinAnimacionesDelSistemaNoHayTransicion() {
        assertEquals(0, CapriPresentation.avatarCrossfadeMillis(animationsEnabled = false))
        assertEquals(0, CapriPresentation.indicatorMillis(animationsEnabled = false))
    }

    @Test
    fun losIndicadoresUsanTransicionesCortas() {
        val ms = CapriPresentation.indicatorMillis(animationsEnabled = true)
        assertTrue("duración inesperada: $ms", ms in 100..300)
    }

    @Test
    fun losEstadosInternosDeExpresionNoCambian() {
        // Guarda de compatibilidad: la implementación visual NO debe
        // renombrar ni ampliar los estados internos (9.9B-1/2).
        assertEquals(
            listOf(
                CapriExpressionState.NORMAL,
                CapriExpressionState.HAPPY,
                CapriExpressionState.THINKING,
                CapriExpressionState.CURIOUS,
                CapriExpressionState.SURPRISED,
                CapriExpressionState.ANGRY
            ),
            CapriExpressionState.entries.toList()
        )
    }

    // ESTADOS VISUALES DINÁMICOS (9.9B-3 §3): prioridad
    // habla > pensamiento > emoción.

    @Test
    fun prioridadDeEstados_hablaGanaSobrePensamientoYEmocion() {
        // Habla + pensamiento → domina la habla.
        val hablandoYEsp = CapriPresentation.resolve(
            isSpeaking = true, isWaiting = true,
            emotion = CapriExpressionState.HAPPY
        )
        assertEquals(CapriVisualMode.SPEAKING, hablandoYEsp.mode)
        assertTrue(hablandoYEsp.showSpeakingIndicator)
        assertFalse(hablandoYEsp.showWaitingIndicator)

        // Solo pensamiento → THINKING.
        val pensando = CapriPresentation.resolve(
            isSpeaking = false, isWaiting = true,
            emotion = CapriExpressionState.HAPPY
        )
        assertEquals(CapriVisualMode.THINKING, pensando.mode)

        // Solo emoción vigente.
        val enCalma = CapriPresentation.resolve(
            isSpeaking = false, isWaiting = false,
            emotion = CapriExpressionState.HAPPY
        )
        assertEquals(CapriVisualMode.EMOTION, enCalma.mode)

        // Habla sola → SPEAKING.
        val hablando = CapriPresentation.resolve(
            isSpeaking = true, isWaiting = false,
            emotion = CapriExpressionState.HAPPY
        )
        assertEquals(CapriVisualMode.SPEAKING, hablando.mode)
    }

    @Test
    fun pensamientoDuranteEspera_muestraThinkingSinTocarLaEmocion() {
        for (emocion in CapriExpressionState.entries) {
            val estado = CapriPresentation.resolve(
                isSpeaking = false, isWaiting = true, emotion = emocion
            )
            // El avatar muestra THINKING…
            assertEquals(CapriExpressionState.THINKING, estado.avatarExpression)
            assertTrue(estado.showWaitingIndicator)
            // …y la emoción subyacente queda intacta (no se sobrescribe).
            assertEquals(emocion, estado.emotion)
        }
    }

    @Test
    fun recuperacionDeExpresion_trasElPensamiento() {
        for (emocion in CapriExpressionState.entries) {
            // Espera: THINKING en pantalla.
            assertEquals(
                CapriExpressionState.THINKING,
                CapriPresentation.resolve(false, true, emocion).avatarExpression
            )
            // Al publicar (isWaiting=false): la expresión del turno
            // vuelve a mostrarse, sin residuos del pensamiento.
            val recuperado = CapriPresentation.resolve(false, false, emocion)
            assertEquals(emocion, recuperado.avatarExpression)
            assertEquals(CapriVisualMode.EMOTION, recuperado.mode)
        }
    }

    @Test
    fun hablaDuranteLocucion_senalIndependienteDeLaEmocion() {
        val emocion = CapriExpressionState.CURIOUS
        val estado = CapriPresentation.resolve(
            isSpeaking = true, isWaiting = false, emotion = emocion
        )
        // La señal de habla no borra ni reemplaza la emoción:
        // el avatar sigue mostrando la expresión emocional y la
        // emoción subyacente se conserva.
        assertEquals(emocion, estado.avatarExpression)
        assertEquals(emocion, estado.emotion)
        assertTrue(estado.showSpeakingIndicator)
        assertEquals(CapriVisualMode.SPEAKING, estado.mode)
        // No existe estado emocional HABLA: solo 6 estados internos.
        assertEquals(6, CapriExpressionState.entries.size)
    }

    @Test
    fun recuperacionDespuesDeStop_estadoCorrecto() {
        val emocion = CapriExpressionState.SURPRISED
        // Durante la locución…
        val durante = CapriPresentation.resolve(true, false, emocion)
        assertTrue(durante.showSpeakingIndicator)
        // STOP (voice.stop + cancelación): sin habla, sin espera.
        val trasStop = CapriPresentation.resolve(false, false, emocion)
        assertEquals(CapriVisualMode.EMOTION, trasStop.mode)
        assertEquals(emocion, trasStop.avatarExpression)
        assertFalse(trasStop.showSpeakingIndicator)
        assertFalse(trasStop.showWaitingIndicator)
    }

    @Test
    fun cambiosRapidosDeEstado_siempreDeterministas() {
        val emocion = CapriExpressionState.ANGRY
        // Secuencia rápida: habla → espera → habla+espera → calma.
        val pasos = listOf(
            true to false,
            false to true,
            true to true,
            false to false
        )
        for ((speaking, waiting) in pasos) {
            val a = CapriPresentation.resolve(speaking, waiting, emocion)
            val b = CapriPresentation.resolve(speaking, waiting, emocion)
            // Misma entrada → misma salida (sin memoria ni carreras).
            assertEquals(a, b)
        }
        // La entrada final determina el resultado final.
        val final = CapriPresentation.resolve(false, false, emocion)
        assertEquals(emocion, final.avatarExpression)
    }

    @Test
    fun eventosAntiguosNoDejanResiduoEnLaDerivacion() {
        // Un evento antiguo (generación obsoleta) solo puede afectar
        // al estado visual si cambia las entradas VIGENTES: la
        // derivación no guarda memoria, así que el mismo estado actual
        // produce siempre el mismo estado visual.
        val emocionVieja = CapriExpressionState.HAPPY
        val emocionNueva = CapriExpressionState.ANGRY
        // El evento viejo ya no está en las entradas; su paso previo
        // no deja residuo alguno.
        CapriPresentation.resolve(false, false, emocionVieja)
        val actual = CapriPresentation.resolve(false, false, emocionNueva)
        assertEquals(emocionNueva, actual.avatarExpression)
        assertEquals(
            CapriPresentation.resolve(false, false, emocionNueva),
            actual
        )
    }

    // HALO VISUAL SINCRONIZADO CON LA VOZ (9.9B-4).

    @Test
    fun haloVisibleSoloMientrasHabla() {
        // Visible durante la locución…
        for (animaciones in listOf(true, false)) {
            assertTrue(
                CapriPresentation.haloSpec(
                    isSpeaking = true, animationsEnabled = animaciones
                ).visible
            )
            // …y ausente cuando speaking es falso.
            assertFalse(
                CapriPresentation.haloSpec(
                    isSpeaking = false, animationsEnabled = animaciones
                ).visible
            )
        }
    }

    @Test
    fun haloRespetaElModoDeAnimacionesDesactivadas() {
        // Con animaciones del sistema desactivadas: duración cero en
        // transición y pulso (halo fijo y directo, sin animación).
        val sinAnimaciones = CapriPresentation.haloSpec(
            isSpeaking = true, animationsEnabled = false
        )
        assertTrue(sinAnimaciones.visible)
        assertEquals(0, sinAnimaciones.fadeMillis)
        assertEquals(0, sinAnimaciones.pulseMillis)

        // Con animaciones: fundido suave (200-300 ms) y pulso sutil.
        val conAnimaciones = CapriPresentation.haloSpec(
            isSpeaking = true, animationsEnabled = true
        )
        assertTrue(
            "fundido inesperado: ${conAnimaciones.fadeMillis}",
            conAnimaciones.fadeMillis in 200..300
        )
        assertTrue(
            "pulso inesperado: ${conAnimaciones.pulseMillis}",
            conAnimaciones.pulseMillis > conAnimaciones.fadeMillis
        )
    }

    @Test
    fun elHaloYLosIndicadoresNoDejanResiduosEnCambiosRapidos() {
        val emocion = CapriExpressionState.HAPPY
        // Cambios rápidos de estado: locución → calma → locución…
        for (speaking in listOf(true, false, true, true, false)) {
            val halo = CapriPresentation.haloSpec(
                isSpeaking = speaking, animationsEnabled = true
            )
            val estado = CapriPresentation.resolve(speaking, false, emocion)
            // Cada paso se deriva SOLO de sus entradas (sin memoria).
            assertEquals(speaking, halo.visible)
            assertEquals(speaking, estado.showSpeakingIndicator)
            assertEquals(
                CapriPresentation.haloSpec(speaking, true),
                halo
            )
        }
        // El paso final (sin habla) no deja indicador ni halo.
        val final = CapriPresentation.resolve(false, false, emocion)
        assertFalse(final.showSpeakingIndicator)
        assertFalse(final.showWaitingIndicator)
        assertFalse(
            CapriPresentation.haloSpec(
                isSpeaking = false, animationsEnabled = true
            ).visible
        )
    }
}
