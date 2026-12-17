
package com.capri.assistant.core

import com.capri.assistant.CapriPersonality
import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.FakeCapriAiClient
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.learning.CapriLearning
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Inyección del motor de inteligencia en el núcleo (Etapa 1).
 *
 * Reglas verificadas:
 * - La conexión real está desactivada por defecto.
 * - El motor externo solo aporta TEXTO; ánimo, expresión,
 *   identidad, seguridad y acciones siguen siendo locales.
 * - El fallback local NUNCA se presenta como respuesta del
 *   motor externo: el origen siempre es real.
 */
class CapriAiIntegrationTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriContextManager.clear()
        CapriLearning.clearAll()
    }

    // DESACTIVADO POR DEFECTO

    @Test
    fun sinClienteTodoSeGeneraConElMotorLocal() {
        val core = CapriCore()
        val turn = core.generateReply("hola")!!

        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, turn.origin)
        assertEquals(CapriPersonality.respond("hola").text, turn.replyText)
    }

    @Test
    fun mensajeEnBlancoNoConsultaAlMotor() {
        val fake = FakeCapriAiClient()
        val core = CapriCore(aiClient = fake)

        assertNull(core.generateReply("   "))
        assertTrue(fake.requests.isEmpty())
    }

    // ÉXITO DEL MOTOR EXTERNO

    @Test
    fun exitoDelMotorUsaSuTextoYOrigenAI() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("Texto generado por el motor de inteligencia."))

        val core = CapriCore(aiClient = fake)
        val turn = core.generateReply("hola")!!

        assertEquals("Texto generado por el motor de inteligencia.", turn.replyText)
        assertEquals(CapriReplyOrigin.AI_ENGINE, turn.origin)
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun contextoEnviadoIncluyeIdentidadYLimites() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))

        val core = CapriCore(aiClient = fake)
        core.generateReply("hola")

        val request = fake.requests[0]
        assertEquals("hola", request.message)
        assertTrue(request.context.contains("IDENTIDAD:"))
        assertTrue(request.context.contains("PRINCIPIOS PROTEGIDOS:"))
    }

    @Test
    fun laRespuestaDelMotorQuedaEnElContextoTemporal() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("Texto del motor."))

        val core = CapriCore(aiClient = fake)
        core.generateReply("hola")

        val contenidos = core.getContext().map { it.content }
        assertTrue(contenidos.contains("Texto del motor."))
    }

    // FALLBACK HONESTO ANTE CADA FALLO

    @Test
    fun fallbackAnteTimeout() {
        verificarFallback(AiResult.Timeout)
    }

    @Test
    fun fallbackAnteErrorDeRed() {
        verificarFallback(AiResult.NetworkError)
    }

    @Test
    fun fallbackAnteErrorHttp() {
        verificarFallback(AiResult.HttpError(503))
    }

    @Test
    fun fallbackAnteRespuestaInvalida() {
        verificarFallback(AiResult.InvalidResponse)
    }

    @Test
    fun fallbackAnteTextoVacioDelMotor() {
        verificarFallback(AiResult.Success("   "))
    }

    @Test
    fun fallbackAnteExcepcionDelCliente() {
        val clienteDefectuoso = object : CapriAiClient {
            override fun ask(request: AiRequest): AiResult {
                throw RuntimeException("cliente roto")
            }
        }

        val core = CapriCore(aiClient = clienteDefectuoso)
        val turn = core.generateReply("hola")!!

        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, turn.origin)
        assertEquals(CapriPersonality.respond("hola").text, turn.replyText)
    }

    // CONTROL LOCAL: ÁNIMO, EXPRESIÓN, SEGURIDAD Y ACCIONES

    @Test
    fun elAnimoYLaExpresionSiguenSiendoLocalesConMotorExterno() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("Cualquier texto del motor."))

        val core = CapriCore(aiClient = fake)
        val turn = core.generateReply("estoy enojado")!!

        // El texto viene del motor, pero el ánimo y la expresión
        // los decide Capri localmente sobre el mensaje.
        assertEquals("Cualquier texto del motor.", turn.replyText)
        assertEquals(com.capri.assistant.CapriMood.ANGRY, turn.mood)
        assertEquals(CapriExpressionState.ANGRY, turn.expression)
    }

    @Test
    fun laSeguridadYLaAutorizacionSiguenBajoControlLocal() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))

        val core = CapriCore(aiClient = fake)

        // La presencia de un motor externo no altera las reglas
        // de autorización de acciones.
        assertFalse(
            core.authorizeAction(
                permissionGranted = true,
                involvesPrivateData = true,
                userAuthorized = false
            )
        )
        assertTrue(
            core.authorizeAction(
                permissionGranted = true,
                involvesPrivateData = true,
                userAuthorized = true
            )
        )
    }

    @Test
    fun elConsentimientoNoSeRelajaConMotorExterno() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))

        val core = CapriCore(aiClient = fake)

        assertNull(
            core.registerLearningObservation(
                id = "l1", evidenceId = "e1",
                subject = com.capri.assistant.learning.LearningSubject.USER,
                observation = "Dato",
                userConfirmed = false
            )
        )
    }

    @Test
    fun idsInvalidosSiguenSinProducirTurnoConMotor() {
        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))

        val core = CapriCore(aiClient = fake)

        assertNull(core.generateReply("hola", messageId = " "))
        assertTrue(fake.requests.isEmpty())
    }

    // UTILIDADES

    private fun verificarFallback(fallo: AiResult) {
        val fake = FakeCapriAiClient()
        fake.enqueue(fallo)

        val core = CapriCore(aiClient = fake)
        val turn = core.generateReply("hola")!!

        // El fallback es el motor local y NUNCA se presenta
        // como generado por el motor externo.
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, turn.origin)
        assertFalse(turn.origin == CapriReplyOrigin.AI_ENGINE)
        assertEquals(CapriPersonality.respond("hola").text, turn.replyText)
        assertNotNull(turn.reasoning)
    }
}
