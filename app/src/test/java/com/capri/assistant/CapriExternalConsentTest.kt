
package com.capri.assistant

import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriEngine
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.ConsentGatedClient
import com.capri.assistant.ai.EXTERNAL_CONSENT_NOTICE
import com.capri.assistant.ai.ExternalOutcome
import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.core.CapriCore
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.experience.ExperienceType
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.interests.InterestSource
import com.capri.assistant.learning.CapriLearning
import com.capri.assistant.learning.LearningSubject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Etapa 5 — consentimiento explícito del motor externo.
 *
 * Por defecto la conexión externa está desactivada; sin
 * consentimiento ninguna solicitud sale del dispositivo; el
 * consentimiento es revocable (también durante una solicitud en
 * vuelo) y es VOLÁTIL de sesión (decisión documentada: no
 * persiste entre reinicios). El consentimiento de aprendizaje
 * local nunca equivale a consentimiento externo.
 */
class CapriExternalConsentTest {

    private val direct = Executor { it.run() }

    @Before
    fun preparar() {
        limpiar()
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

    // ---------------------------------------------------------------
    // 1. Desactivado por defecto
    // ---------------------------------------------------------------

    @Test
    fun elMotorExternoEstaDesactivadoPorDefecto() {
        val fake = ScriptedClient(AiResult.Success("texto externo"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)

        assertFalse(viewModel.externalConsent.value)
        assertEquals(CapriEngine.LOCAL, viewModel.activeEngine.value)
        assertFalse(viewModel.isWaiting.value)

        viewModel.sendMessage("hola")
        // Todo local, sin solicitudes externas.
        assertTrue(fake.requests.isEmpty())
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, viewModel.messages.last().origin)
    }

    // ---------------------------------------------------------------
    // 2. Bloqueado sin consentimiento
    // ---------------------------------------------------------------

    @Test
    fun sinConsentimientoNoSeEnviaNingunaSolicitudExterna() {
        val fake = ScriptedClient(AiResult.Success("texto externo"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)

        viewModel.sendMessage("hola")
        viewModel.sendMessage("otra cosa")

        assertTrue(
            "Sin consentimiento no puede salir ninguna petición",
            fake.requests.isEmpty()
        )
        val respuestas = viewModel.messages
            .drop(1) // el saludo inicial no tiene origen asignado
            .filter { it.author == ChatAuthor.CAPRI }
        assertTrue(respuestas.isNotEmpty())
        assertTrue(respuestas.all { it.origin == CapriReplyOrigin.LOCAL_ENGINE })
    }

    // ---------------------------------------------------------------
    // 3. Permitido después del consentimiento
    // ---------------------------------------------------------------

    @Test
    fun trasElConsentimientoLaSolicitudExternaSePermite() {
        val fake = ScriptedClient(AiResult.Success("texto de Grok"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)

        viewModel.grantExternalConsent()
        assertEquals(CapriEngine.GROK, viewModel.activeEngine.value)

        viewModel.sendMessage("hola")

        assertEquals(1, fake.requests.size)
        assertEquals("hola", fake.requests[0].message)
        val respuesta = viewModel.messages.last()
        assertEquals("texto de Grok", respuesta.text)
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuesta.origin)
    }

    // ---------------------------------------------------------------
    // 4. Revocación
    // ---------------------------------------------------------------

    @Test
    fun revocarElConsentimientoBloqueaNuevasSolicitudes() {
        val fake = ScriptedClient(
            AiResult.Success("texto de Grok"),
            AiResult.Success("no debe llegar")
        )
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)

        viewModel.grantExternalConsent()
        viewModel.sendMessage("primero")
        assertEquals(1, fake.requests.size)

        viewModel.revokeExternalConsent()
        assertEquals(CapriEngine.LOCAL, viewModel.activeEngine.value)
        assertEquals("Motor externo revocado. Usando motor local.", viewModel.status.value)

        viewModel.sendMessage("segundo")

        assertEquals(
            "Tras revocar no puede salir ninguna petición nueva",
            1, fake.requests.size
        )
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, viewModel.messages.last().origin)
    }

    // ---------------------------------------------------------------
    // 5. Revocación durante una solicitud pendiente
    // ---------------------------------------------------------------

    @Test
    fun revocarDuranteUnaSolicitudPendienteCancelaYDescarta() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.Success("resultado que no debe aparecer"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake) // hilo de fondo
        viewModel.grantExternalConsent()

        viewModel.sendMessage("pregunta")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))
        assertTrue(viewModel.isWaiting.value)

        viewModel.revokeExternalConsent()
        gate.countDown()
        fake.finished.await(3, TimeUnit.SECONDS)
        settle()

        // La solicitud en vuelo se canceló y su resultado se
        // descartó: solo saludo + usuario, motor local visible.
        assertEquals(2, viewModel.messages.size)
        assertEquals(CapriEngine.LOCAL, viewModel.activeEngine.value)
        assertEquals("Motor externo revocado. Usando motor local.", viewModel.status.value)
        assertFalse(viewModel.isWaiting.value)
    }

    // ---------------------------------------------------------------
    // 6. Fallback local
    // ---------------------------------------------------------------

    @Test
    fun elFallbackLocalSigueDisponibleTrasFallosDelMotor() {
        val fake = ScriptedClient(AiResult.NetworkError)
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)
        viewModel.grantExternalConsent()

        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertTrue(respuesta.text.isNotBlank())
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuesta.origin)
    }

    // ---------------------------------------------------------------
    // 7. Origen etiquetado
    // ---------------------------------------------------------------

    @Test
    fun elOrigenSeEtiquetaCorrectamente() {
        val fake = ScriptedClient(
            AiResult.Success("texto de Grok"),
            AiResult.Timeout
        )
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)
        viewModel.grantExternalConsent()

        viewModel.sendMessage("primero")
        viewModel.sendMessage("segundo")

        val respuestas = viewModel.messages.filter { it.author == ChatAuthor.CAPRI }
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuestas[1].origin)
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuestas[2].origin)
    }

    // ---------------------------------------------------------------
    // 8. STOP y cancelación
    // ---------------------------------------------------------------

    @Test
    fun stopCancelaLaSolicitudExternaEnCurso() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.Success("no debe aparecer"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake) // hilo de fondo
        viewModel.grantExternalConsent()

        viewModel.sendMessage("pregunta")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        viewModel.stopActions()
        gate.countDown()
        fake.finished.await(3, TimeUnit.SECONDS)
        settle()

        assertEquals(2, viewModel.messages.size)
        assertEquals("Solicitud en curso cancelada.", viewModel.status.value)
        assertFalse(viewModel.isWaiting.value)
    }

    // ---------------------------------------------------------------
    // 9. Sin datos personales en el contexto externo
    // ---------------------------------------------------------------

    @Test
    fun elContextoExternoNoContieneDatosPersonales() {
        CapriInterests.registerEvidence(
            "Música", "Géneros musicales", "e1", InterestSource.CONVERSATION
        )
        val coreDatos = CapriCore()
        coreDatos.registerExperience("x1", "Un logro muy personal", ExperienceType.CONVERSATION)
        coreDatos.confirmExperience("x1")
        coreDatos.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Le gusta el café",
            userConfirmed = true
        )

        val fake = ScriptedClient(AiResult.Success("ok"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)
        viewModel.grantExternalConsent()

        viewModel.sendMessage("hola")

        val enviado = fake.requests[0].context
        assertTrue(enviado.contains("IDENTIDAD:"))
        assertTrue(enviado.contains("LÍMITES:"))
        assertFalse(enviado.contains("INTERESES ACTIVOS"))
        assertFalse(enviado.contains("EXPERIENCIAS CONFIRMADAS"))
        assertFalse(enviado.contains("APRENDIZAJES"))
        assertFalse(enviado.contains("Le gusta el café"))
    }

    // ---------------------------------------------------------------
    // 10. Persistencia del consentimiento (decisión documentada)
    // ---------------------------------------------------------------

    @Test
    fun elConsentimientoNoPersisteEntreSesiones() {
        // DECISIÓN DOCUMENTADA: el consentimiento es volátil de
        // sesión (ver CapriExternalConsent.kt y
        // EXTERNAL_CONSENT_NOTICE). Un ViewModel nuevo (sesión
        // nueva) vuelve a tener el motor externo desactivado.
        val primera = CapriChatViewModel(
            aiClientOverride = ScriptedClient(AiResult.Success("ok")),
            executor = direct
        )
        primera.grantExternalConsent()
        assertEquals(CapriEngine.GROK, primera.activeEngine.value)

        val segunda = CapriChatViewModel(
            aiClientOverride = ScriptedClient(AiResult.Success("ok")),
            executor = direct
        )
        assertFalse(segunda.externalConsent.value)
        assertEquals(CapriEngine.LOCAL, segunda.activeEngine.value)
    }

    // ---------------------------------------------------------------
    // Consentimiento de aprendizaje local ≠ externo
    // ---------------------------------------------------------------

    @Test
    fun elConsentimientoDeAprendizajeLocalNoHabilitaElMotorExterno() {
        val core = CapriCore()
        core.registerLearningObservation(
            id = "l1", evidenceId = "e1",
            subject = LearningSubject.USER,
            observation = "Dato confirmado por el usuario",
            userConfirmed = true
        )

        val fake = ScriptedClient(AiResult.Success("texto externo"))
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)

        viewModel.sendMessage("hola")

        assertTrue(fake.requests.isEmpty())
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, viewModel.messages.last().origin)
    }

    // ---------------------------------------------------------------
    // Aviso previo de consentimiento
    // ---------------------------------------------------------------

    @Test
    fun elAvisoDeConsentimientoExplicaElFlujoDeDatos() {
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("Cloudflare"))
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("Grok"))
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("historial"))
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("NO se envían"))
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("retención"))
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("revocarse"))
        assertTrue(EXTERNAL_CONSENT_NOTICE.contains("aprendizaje local"))
    }

    // ---------------------------------------------------------------
    // Interfaz: motor, espera y errores sin datos sensibles
    // ---------------------------------------------------------------

    @Test
    fun laInterfazReflejaMotorEsperaYErroresSinDatosSensibles() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.NetworkError)
        val viewModel = CapriChatViewModel(aiClientOverride = fake) // hilo de fondo
        viewModel.grantExternalConsent()

        assertEquals(CapriEngine.GROK, viewModel.activeEngine.value)

        viewModel.sendMessage("MENSAJE-SECRETO-DEL-USUARIO")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        // Estados de conexión y espera visibles.
        assertTrue(viewModel.isWaiting.value)
        assertEquals("Conectando con el motor externo…", viewModel.status.value)

        gate.countDown()
        awaitReply(viewModel)

        // Error genérico, sin información sensible.
        assertFalse(viewModel.isWaiting.value)
        val estado = viewModel.status.value
        assertTrue(estado.contains("Intención detectada:"))
        assertTrue(estado.contains("Motor local"))
        assertTrue(estado.contains("error de conexión"))
        assertFalse(estado.contains("MENSAJE-SECRETO-DEL-USUARIO"))
        assertEquals(CapriEngine.GROK, viewModel.activeEngine.value)

        // Tras revocar, el motor visible vuelve a LOCAL.
        viewModel.revokeExternalConsent()
        assertEquals(CapriEngine.LOCAL, viewModel.activeEngine.value)
    }

    // ---------------------------------------------------------------
    // Decorador de consentimiento (unidad)
    // ---------------------------------------------------------------

    @Test
    fun elDecoradorDeConsentimientoBloqueaSinAutorizar() {
        val interno = ScriptedClient(AiResult.Success("ok"))
        val gated = ConsentGatedClient(interno)

        // Sin consentimiento: bloqueado, sin llegar al cliente.
        val bloqueado = gated.ask(AiRequest(message = "hola"))
        assertTrue(bloqueado is AiResult.InvalidResponse)
        assertTrue(interno.requests.isEmpty())
        assertTrue(gated.lastOutcome is ExternalOutcome.Blocked)

        // Con consentimiento: pasa al cliente.
        gated.grant()
        val permitido = gated.ask(AiRequest(message = "hola"))
        assertTrue(permitido is AiResult.Success)
        assertEquals(1, interno.requests.size)
        assertTrue(gated.lastOutcome is ExternalOutcome.Success)

        // Tras revocar: vuelve a estar bloqueado.
        gated.revoke()
        val trasRevocar = gated.ask(AiRequest(message = "hola"))
        assertTrue(trasRevocar is AiResult.InvalidResponse)
        assertEquals(1, interno.requests.size)
    }

    @Test
    fun laCancelacionNoDejaUnEstadoObsoleto() {
        val interno = object : CapriAiClient {
            var cancelar = false
            override fun ask(request: AiRequest): AiResult =
                if (cancelar) throw CancellationException("cancelada")
                else AiResult.Success("ok")
        }
        val gated = ConsentGatedClient(interno)
        gated.grant()

        gated.ask(AiRequest(message = "uno"))
        assertTrue(gated.lastOutcome is ExternalOutcome.Success)

        // La cancelación debe reflejarse como tal: nunca conservar
        // el outcome obsoleto de la llamada anterior.
        interno.cancelar = true
        val error = try {
            gated.ask(AiRequest(message = "dos"))
            null
        } catch (lanzada: Throwable) {
            lanzada
        }
        assertTrue(error is CancellationException)
        assertTrue(gated.lastOutcome is ExternalOutcome.Cancelled)
    }

    @Test
    fun sinEndpointLaInterfazNoOfreceElMotorExterno() {
        // Sin endpoint configurado no hay motor externo que
        // autorizar: la interfaz no debe dar a entender que Grok
        // esté disponible.
        val sinEndpoint = CapriChatViewModel(executor = direct)
        assertFalse(sinEndpoint.externalAvailable)

        val conCliente = CapriChatViewModel(
            aiClientOverride = ScriptedClient(AiResult.Success("ok")),
            executor = direct
        )
        assertTrue(conCliente.externalAvailable)
    }

    // ---------------------------------------------------------------
    // Ausencia de registros sensibles en logs
    // ---------------------------------------------------------------

    @Test
    fun noSeRegistraNadaEnLogsDuranteElFlujoCompleto() {
        val secretos = listOf(
            "MENSAJE-SECRETO-DEL-USUARIO",
            "CONTEXTO-SECRETO-DEL-USUARIO",
            "TOKEN-SECRETO-DEL-APK"
        )
        val capturedOut = ByteArrayOutputStream()
        val capturedErr = ByteArrayOutputStream()
        val outReal = System.out
        val errReal = System.err
        try {
            System.setOut(PrintStream(capturedOut))
            System.setErr(PrintStream(capturedErr))

            val fake = ScriptedClient(AiResult.Success("respuesta"))
            val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = direct)
            viewModel.grantExternalConsent()
            viewModel.sendMessage("MENSAJE-SECRETO-DEL-USUARIO")
            viewModel.revokeExternalConsent()
            viewModel.sendMessage("MENSAJE-SECRETO-DEL-USUARIO")
        } finally {
            System.setOut(outReal)
            System.setErr(errReal)
        }

        val salida = capturedOut.toString(Charsets.UTF_8.name()) +
            capturedErr.toString(Charsets.UTF_8.name())
        for (secreto in secretos) {
            assertFalse(
                "El secreto '$secreto' apareció en la salida de logs",
                salida.contains(secreto)
            )
        }
    }

    // ---------------------------------------------------------------
    // Utilidades
    // ---------------------------------------------------------------

    private fun awaitReply(viewModel: CapriChatViewModel) {
        val limite = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < limite) {
            if (viewModel.messages.count { it.author == ChatAuthor.CAPRI } >= 2) return
            Thread.sleep(10)
        }
        assertEquals(
            2, viewModel.messages.count { it.author == ChatAuthor.CAPRI }
        )
    }

    /** Margen para que un resultado tardío intente publicarse. */
    private fun settle() {
        Thread.sleep(200)
    }

    private class ScriptedClient(vararg resultados: AiResult) : CapriAiClient {
        private val cola = ArrayDeque(resultados.toList())
        val requests = mutableListOf<AiRequest>()

        override fun ask(request: AiRequest): AiResult {
            requests.add(request)
            return cola.removeFirst()
        }
    }

    private class GatedClient(
        private val gate: CountDownLatch,
        private val resultado: AiResult
    ) : CapriAiClient {
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)

        override fun ask(request: AiRequest): AiResult {
            started.countDown()
            try {
                gate.await()
            } catch (_: InterruptedException) {
            }
            finished.countDown()
            return resultado
        }
    }
}
