
package com.capri.assistant.core

import com.capri.assistant.CapriPersonality
import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.AiTurnAuthor
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.FakeCapriAiClient
import com.capri.assistant.ai.MAX_HISTORY_TURNS
import com.capri.assistant.ai.MAX_REPLY_LENGTH
import com.capri.assistant.ai.MAX_TURN_LENGTH
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.context.ContextType
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.learning.CapriLearning
import kotlin.coroutines.cancellation.CancellationException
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

    // LÍMITE DE LONGITUD DE LA RESPUESTA (I-1)

    @Test
    fun respuestaDentroDelLimiteSeAcepta() {
        val fake = FakeCapriAiClient()
        val texto = "x".repeat(MAX_REPLY_LENGTH)
        fake.enqueue(AiResult.Success(texto))

        val core = CapriCore(aiClient = fake)
        val turn = core.generateReply("hola")!!

        assertEquals(texto, turn.replyText)
        assertEquals(CapriReplyOrigin.AI_ENGINE, turn.origin)
    }

    @Test
    fun respuestaPorEncimaDelLimiteCaeAlFallbackSinLlegarAlChat() {
        val fake = FakeCapriAiClient()
        val enorme = "x".repeat(MAX_REPLY_LENGTH + 1)
        fake.enqueue(AiResult.Success(enorme))

        val core = CapriCore(aiClient = fake)
        val turn = core.generateReply("hola")!!

        // Tratada como InvalidResponse: fallback local honesto.
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, turn.origin)
        assertEquals(CapriPersonality.respond("hola").text, turn.replyText)

        // El texto enorme no llega al chat ni al contexto temporal.
        assertFalse(turn.replyText.contains(enorme))
        assertTrue(core.getContext().none { it.content.contains(enorme) })
    }

    // CANCELACIÓN ASÍNCRONA (I-2)

    @Test
    fun laCancelacionDelClienteSePropagaYNoSeAbsorbe() {
        val clienteCancelante = object : CapriAiClient {
            override fun ask(request: AiRequest): AiResult {
                throw CancellationException("operación cancelada")
            }
        }

        val core = CapriCore(aiClient = clienteCancelante)

        var propagada: CancellationException? = null
        try {
            core.generateReply("hola")
        } catch (e: CancellationException) {
            propagada = e
        }

        // La cancelación no se convierte en fallback: se propaga
        // al llamador para que la corrutina se cancele de verdad.
        assertNotNull(propagada)
    }

    // HISTORIAL CONVERSACIONAL (M-1)

    @Test
    fun elHistorialIncluyeElDialogoRecienteEnOrdenCronologico() {
        val local = CapriCore()
        local.generateReply("primera pregunta")
        local.generateReply("segunda pregunta")

        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        CapriCore(aiClient = fake).generateReply("tercera pregunta")

        val history = fake.requests[0].history

        assertEquals(4, history.size)
        assertEquals(AiTurnAuthor.USER, history[0].author)
        assertEquals("primera pregunta", history[0].text)
        assertEquals(AiTurnAuthor.CAPRI, history[1].author)
        assertEquals(AiTurnAuthor.USER, history[2].author)
        assertEquals("segunda pregunta", history[2].text)
        assertEquals(AiTurnAuthor.CAPRI, history[3].author)
    }

    @Test
    fun elHistorialNoIncluyeElMensajeActual() {
        val local = CapriCore()
        local.generateReply("previo")

        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        CapriCore(aiClient = fake).generateReply("actual")

        val request = fake.requests[0]
        assertEquals("actual", request.message)
        assertTrue(request.history.none { it.text == "actual" })
    }

    @Test
    fun elHistorialEstaLimitadoEnCantidadYConservaLosRecientes() {
        val local = CapriCore()
        for (i in 1..(MAX_HISTORY_TURNS + 2)) {
            local.generateReply("mensaje $i")
        }

        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        CapriCore(aiClient = fake).generateReply("mensaje final")

        val history = fake.requests[0].history

        assertEquals(MAX_HISTORY_TURNS, history.size)
        assertTrue(history.any { it.text == "mensaje ${MAX_HISTORY_TURNS + 2}" })
        assertTrue(history.none { it.text == "mensaje 1" })
    }

    @Test
    fun elHistorialTruncaTurnosMuyLargos() {
        val local = CapriCore()
        local.generateReply("z".repeat(MAX_TURN_LENGTH + 200))

        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        CapriCore(aiClient = fake).generateReply("hola")

        val history = fake.requests[0].history

        assertEquals(AiTurnAuthor.USER, history[0].author)
        assertEquals(MAX_TURN_LENGTH, history[0].text.length)
    }

    @Test
    fun elHistorialSoloIncluyeElDialogoNoNotasInternas() {
        val local = CapriCore()
        local.generateReply("hola")

        // Nota interna de Capri: NO forma parte del diálogo.
        local.registerContext(
            id = "nota-interna-1",
            content = "NOTA INTERNA DE CAPRI",
            type = ContextType.TOPIC,
            importance = 3
        )

        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        CapriCore(aiClient = fake).generateReply("y ahora")

        val history = fake.requests[0].history

        assertTrue(history.none { it.text.contains("NOTA INTERNA") })
    }

    @Test
    fun elHistorialNoSobreviveALaLimpiezaDeSesion() {
        val local = CapriCore()
        local.generateReply("previo")
        local.clearSessionContext()

        val fake = FakeCapriAiClient()
        fake.enqueue(AiResult.Success("ok"))
        CapriCore(aiClient = fake).generateReply("nueva sesión")

        // Memoria volátil de la sesión: sin datos de sesiones
        // anteriores ni memoria permanente.
        assertTrue(fake.requests[0].history.isEmpty())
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
