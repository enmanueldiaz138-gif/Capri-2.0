
package com.capri.assistant

import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriAiConfig
import com.capri.assistant.ai.CapriHttpClient
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.IntentoToken
import com.capri.assistant.ai.OperacionesProveedor
import com.capri.assistant.ai.PlayIntegrityTokenSource
import com.capri.assistant.ai.RecuperacionProveedor
import com.capri.assistant.ai.MAX_REPLY_LENGTH
import com.capri.assistant.activity.CapriActivity
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.core.CapriCore
import com.capri.assistant.experience.CapriExperience
import com.capri.assistant.initiative.CapriInitiative
import com.capri.assistant.interests.CapriInterests
import com.capri.assistant.learning.CapriLearning
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Integración Etapa 4: CapriChatViewModel + motor externo.
 *
 * Cubre los once escenarios: respuesta válida, fallback por
 * conexión/timeout/401/429/502, respuesta inválida, cancelación,
 * solicitudes simultáneas, resultados antiguos, ánimo/expresión
 * locales, origen de respuesta e hilo principal nunca bloqueado.
 *
 * Etapa 5: el motor externo requiere consentimiento explícito;
 * estas pruebas lo autorizan (el bloqueo sin consentimiento se
 * cubre en CapriExternalConsentTest).
 */
class CapriChatAiIntegrationTest {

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

    /** ViewModel con motor externo YA AUTORIZADO (consentimiento). */
    private fun vmAutorizado(
        fake: CapriAiClient,
        executor: Executor? = direct
    ): CapriChatViewModel {
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = executor)
        viewModel.grantExternalConsent()
        return viewModel
    }

    // ---------------------------------------------------------------
    // 1. Respuesta válida del motor externo
    // ---------------------------------------------------------------

    @Test
    fun respuestaValidaDelMotorUsaSuTextoYOrigenAI() {
        val fake = ScriptedClient(AiResult.Success("texto generado por Grok"))
        val viewModel = vmAutorizado(fake)

        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertEquals(ChatAuthor.CAPRI, respuesta.author)
        assertEquals("texto generado por Grok", respuesta.text)
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuesta.origin)
        assertEquals(1, fake.requests.size)
        assertEquals("hola", fake.requests[0].message)
    }

    // ---------------------------------------------------------------
    // 2-4. Fallback local ante errores (nunca etiquetado como AI)
    // ---------------------------------------------------------------

    @Test
    fun fallbackPorErrorDeConexion() = assertFallbackLocal(AiResult.NetworkError)

    @Test
    fun fallbackPorTimeout() = assertFallbackLocal(AiResult.Timeout)

    @Test
    fun fallbackPorHttp401() = assertFallbackLocal(AiResult.HttpError(401))

    @Test
    fun fallbackPorHttp429() = assertFallbackLocal(AiResult.HttpError(429))

    @Test
    fun fallbackPorHttp502() = assertFallbackLocal(AiResult.HttpError(502))

    private fun assertFallbackLocal(resultado: AiResult) {
        val fake = ScriptedClient(resultado)
        val viewModel = vmAutorizado(fake)

        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertEquals(ChatAuthor.CAPRI, respuesta.author)
        assertTrue(respuesta.text.isNotBlank())
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuesta.origin)
    }

    // ---------------------------------------------------------------
    // 5. Respuesta inválida
    // ---------------------------------------------------------------

    @Test
    fun respuestaInvalidaCaeAlFallback() {
        assertFallbackLocal(AiResult.InvalidResponse)
    }

    @Test
    fun respuestaVaciaDelMotorCaeAlFallback() {
        assertFallbackLocal(AiResult.Success(""))
    }

    @Test
    fun respuestaExcesivamenteLargaCaeAlFallback() {
        assertFallbackLocal(AiResult.Success("x".repeat(MAX_REPLY_LENGTH + 1)))
    }

    // ---------------------------------------------------------------
    // 6. Cancelación de solicitudes (STOP)
    // ---------------------------------------------------------------

    @Test
    fun stopCancelaLaSolicitudEnCursoYNoPublicaSuResultado() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.Success("no debe aparecer"))
        val viewModel = vmAutorizado(fake, executor = null)

        viewModel.sendMessage("pregunta larga")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        viewModel.stopActions()
        gate.countDown()
        fake.finished.await(3, TimeUnit.SECONDS)
        settle()

        // Solo saludo + mensaje del usuario: el resultado
        // cancelado jamás se publica (aunque el cliente lo haya
        // devuelto, su generación quedó invalidada).
        assertEquals(2, viewModel.messages.size)
        assertEquals(ChatAuthor.USER, viewModel.messages[1].author)
        assertEquals("Solicitud en curso cancelada.", viewModel.status.value)
    }

    @Test
    fun clearSessionCancelaLaSolicitudEnCurso() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.Success("no debe aparecer"))
        val viewModel = vmAutorizado(fake, executor = null)

        viewModel.sendMessage("pregunta larga")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        viewModel.clearSession()
        gate.countDown()
        fake.finished.await(3, TimeUnit.SECONDS)
        settle()

        // En la sesión nueva solo está el aviso de limpieza.
        assertEquals(1, viewModel.messages.size)
        assertEquals("Contexto de sesión limpiado.", viewModel.status.value)
    }

    // ---------------------------------------------------------------
    // 7. Solicitudes simultáneas
    // ---------------------------------------------------------------

    @Test
    fun solicitudesSimultaneasSoloProducenUnaRespuesta() {
        val gate = CountDownLatch(1)
        val fake = FirstGatedClient(
            gate = gate,
            first = AiResult.Success("respuesta de la solicitud antigua"),
            second = AiResult.Success("respuesta de la solicitud nueva")
        )
        val viewModel = vmAutorizado(fake, executor = null)

        viewModel.sendMessage("primero")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))
        viewModel.sendMessage("segundo")

        gate.countDown()
        awaitReplies(viewModel, expectedCapri = 2)

        // Exactamente UNA respuesta por turno entregado: la del
        // turno vigente. La solicitud sustituida no duplica nada.
        val respuestas = viewModel.messages.filter { it.author == ChatAuthor.CAPRI }
        assertEquals(2, respuestas.size) // saludo + respuesta vigente
        assertEquals("respuesta de la solicitud nueva", respuestas.last().text)
    }

    // ---------------------------------------------------------------
    // 8. Resultados antiguos no sobrescriben conversaciones nuevas
    // ---------------------------------------------------------------

    @Test
    fun respuestaAntiguaNoSobrescribeLaConversacionNueva() {
        val gate = CountDownLatch(1)
        val fake = FirstGatedClient(
            gate = gate,
            first = AiResult.Success("resultado antiguo"),
            second = AiResult.Success("resultado nuevo")
        )
        val viewModel = vmAutorizado(fake, executor = null)

        viewModel.sendMessage("primero")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))
        viewModel.sendMessage("segundo")
        awaitReplies(viewModel, expectedCapri = 2)

        val mensajesTrasNuevo = viewModel.messages.map { it.text }
        val estadoTrasNuevo = viewModel.status.value

        // La solicitud antigua termina AHORA (tarde) con un
        // resultado válido: no debe modificar nada.
        gate.countDown()
        fake.finished.await(3, TimeUnit.SECONDS)
        settle()

        assertEquals(mensajesTrasNuevo, viewModel.messages.map { it.text })
        assertEquals(estadoTrasNuevo, viewModel.status.value)
        assertFalse(viewModel.messages.any { it.text == "resultado antiguo" })
    }

    // ---------------------------------------------------------------
    // 9. Ánimo y expresión bajo control local
    // ---------------------------------------------------------------

    @Test
    fun elAnimoYLaExpresionSiguenSiendoLocalesConMotorExterno() {
        val mensaje = "capri, ayudame con algo"

        val local = CapriCore().generateReply(mensaje)!!
        val conMotor = vmAutorizado(
            ScriptedClient(AiResult.Success("texto del modelo"))
        )
        conMotor.sendMessage(mensaje)

        val respuesta = conMotor.messages.last()
        // El texto viene del motor, pero ánimo y expresión son los
        // mismos que decide la personalidad local.
        assertEquals("texto del modelo", respuesta.text)
        assertEquals(local.mood, respuesta.mood)
        assertEquals(local.expression, respuesta.expression)
        assertEquals(local.expression, conMotor.expression.value)
    }

    // ---------------------------------------------------------------
    // 10. Origen correcto de cada respuesta
    // ---------------------------------------------------------------

    @Test
    fun cadaRespuestaConservaSuOrigenReal() {
        val fake = ScriptedClient(
            AiResult.Success("texto del motor"),
            AiResult.NetworkError
        )
        val viewModel = vmAutorizado(fake)

        viewModel.sendMessage("primero")
        viewModel.sendMessage("segundo")

        val respuestas = viewModel.messages.filter { it.author == ChatAuthor.CAPRI }
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuestas[1].origin)
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuestas[2].origin)
    }

    // ---------------------------------------------------------------
    // 11. El hilo principal nunca se bloquea
    // ---------------------------------------------------------------

    @Test
    fun sendMessageNuncaBloqueaAlLlamadorDuranteLaRed() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.Success("llegó tarde"))
        val viewModel = vmAutorizado(fake, executor = null) // hilo de fondo

        val inicio = System.nanoTime()
        viewModel.sendMessage("pregunta")
        val transcurridoMs = (System.nanoTime() - inicio) / 1_000_000

        // sendMessage volvió inmediatamente con la solicitud aún
        // en vuelo: el hilo del llamador no esperó la red.
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))
        assertTrue("sendMessage bloqueó ${transcurridoMs}ms", transcurridoMs < 1_000)
        assertEquals(2, viewModel.messages.size)

        gate.countDown()
        awaitReplies(viewModel, expectedCapri = 2)
        assertEquals("llegó tarde", viewModel.messages.last().text)
    }

    // ---------------------------------------------------------------
    // Configuración: conexión desactivada por defecto
    // ---------------------------------------------------------------

    @Test
    fun sinEndpointLaConexionQuedaDesactivadaYTodoEsLocal() {
        assertEquals("", CapriAiConfig.ENDPOINT)
        assertEquals(0L, CapriAiConfig.GCP_PROJECT_NUMBER)
        assertFalse(CapriAiConfig.canBuildExternalClient())
        // El placeholder nunca es una URL funcional real.
        assertTrue(CapriHttpClient.PLACEHOLDER_ENDPOINT.endsWith(".invalid"))

        val viewModel = CapriChatViewModel(executor = direct) // sin cliente
        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuesta.origin)
    }

    @Test
    fun sinPlayServicesLaIntegridadFallidaCaeEnMotorLocalSinTransmitir() {
        // Corrección 2: si Google Play Services no está disponible,
        // el proveedor real de integridad falla SIN LANZAR, la
        // solicitud externa NO se transmite (sin token válido) y
        // CAPRI continúa funcionando con LOCAL_ENGINE.
        val integridadRota = PlayIntegrityTokenSource({
            throw IllegalStateException("Play Services no disponible")
        })
        assertNull(integridadRota.tokenFor("hash-cualquiera"))

        // Cliente REAL con la fuente de integridad rota: jamás
        // llega a transmitir (fail-closed) y el fallback es local.
        val cliente = CapriHttpClient(
            endpoint = "http://127.0.0.1:1",
            integrity = integridadRota
        )
        val viewModel = vmAutorizado(cliente)
        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertEquals(ChatAuthor.CAPRI, respuesta.author)
        assertTrue(respuesta.text.isNotBlank())
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuesta.origin)
    }

    @Test
    fun recuperacionFallidaDelProveedorNoTransmiteYUsaMotorLocal() {
        // Corrección de auditoría B: si el proveedor expira y la
        // recuperación falla, NO hay token válido → la solicitud
        // externa NO se envía (fail-closed) y CAPRI continúa con
        // LOCAL_ENGINE.
        val opsRotas = object : OperacionesProveedor {
            override fun preparar(): Boolean = false
            override fun descartar(identidad: Any): Boolean = true
            override fun pedirToken(requestHash: String): IntentoToken =
                IntentoToken.ProveedorInvalido("agotado")
        }
        val fuente = PlayIntegrityTokenSource({ RecuperacionProveedor(opsRotas) })
        assertNull(fuente.tokenFor("hash-cualquiera"))

        val cliente = CapriHttpClient(
            endpoint = "http://127.0.0.1:1",
            integrity = fuente
        )
        val viewModel = vmAutorizado(cliente)
        viewModel.sendMessage("hola")

        val respuesta = viewModel.messages.last()
        assertEquals(ChatAuthor.CAPRI, respuesta.author)
        assertTrue(respuesta.text.isNotBlank())
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, respuesta.origin)
    }

    @Test
    fun stopSinSolicitudesConservaElTextoExistente() {
        val viewModel = CapriChatViewModel(executor = direct)
        viewModel.stopActions()
        assertEquals("No hay acciones pendientes.", viewModel.status.value)
    }

    // ---------------------------------------------------------------
    // 12. STOP antes de la solicitud externa: el turno obsoleto
    //     jamás inicia la petición ni publica una respuesta
    // ---------------------------------------------------------------

    @Test
    fun stopAntesDeLaSolicitudExternaNoIniciaPeticionNiPublicaRespuesta() {
        val fake = ScriptedClient(AiResult.Success("no debía llegar"))
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            hiloRespuesta = Thread(runnable, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = vmAutorizado(fake, executor = ejecutor)

        // Costura inmediatamente ANTES de client.ask().
        val enCostura = CountDownLatch(1)
        val liberarCostura = CountDownLatch(1)
        viewModel.testHookBeforeExternalRequest = {
            enCostura.countDown()
            esperar(liberarCostura)
        }

        viewModel.sendMessage("hola")
        assertTrue("La tarea no alcanzó la costura", enCostura.await(3, TimeUnit.SECONDS))

        // STOP con la tarea aún detenida en la costura.
        viewModel.stopActions()

        // Al liberar la costura, la tarea debe detectar que su
        // generación ya no es la vigente y abortar SIN iniciar
        // ninguna solicitud externa.
        liberarCostura.countDown()
        val hilo = hiloRespuesta!!
        hilo.join(5_000)

        assertFalse("La tarea debía terminar", hilo.isAlive)
        assertTrue(
            "El cliente externo no debía recibir solicitudes",
            fake.requests.isEmpty()
        )
        // Ninguna respuesta antigua se publica: saludo + usuario.
        assertEquals(2, viewModel.messages.size)
        assertFalse(viewModel.isWaiting.value)
    }

    // ---------------------------------------------------------------
    // 13. Caso C — STOP durante una solicitud ya iniciada: se
    //     solicita su cancelación y la respuesta antigua jamás se
    //     publica
    // ---------------------------------------------------------------

    @Test
    fun stopDuranteUnaSolicitudIniciadaCancelaYNoPublicaRespuestaAntigua() {
        val gate = CountDownLatch(1)
        val fake = GatedClient(gate, AiResult.Success("respuesta antigua"))
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            hiloRespuesta = Thread(runnable, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = vmAutorizado(fake, executor = ejecutor)

        viewModel.sendMessage("hola")
        // La solicitud COMENZÓ legítimamente (ya está dentro del
        // cliente) cuando llega STOP.
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))
        viewModel.stopActions()
        gate.countDown()
        assertTrue(fake.finished.await(3, TimeUnit.SECONDS))

        val hilo = hiloRespuesta!!
        hilo.join(5_000)
        assertFalse("La tarea debía terminar", hilo.isAlive)

        // La cancelación se solicitó y la respuesta antigua jamás
        // aparece como respuesta válida de Capri.
        assertTrue(viewModel.status.value.contains("cancelada"))
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.text == "respuesta antigua" })
    }

    // ---------------------------------------------------------------
    // 14. Caso D — un turno nuevo tras STOP funciona y no hereda la
    //     cancelación del turno anterior
    // ---------------------------------------------------------------

    @Test
    fun unTurnoNuevoTrasStopNoHeredaLaCancelacionDelAnterior() {
        val gate = CountDownLatch(1)
        val fake = FirstGatedClient(
            gate,
            AiResult.Success("antigua no publicada"),
            AiResult.Success("nueva ok")
        )
        val hilos = mutableListOf<Thread>()
        val ejecutor = Executor { runnable ->
            val hilo = Thread(runnable, "capri-reply").apply {
                isDaemon = true
                start()
            }
            synchronized(hilos) { hilos.add(hilo) }
        }
        val viewModel = vmAutorizado(fake, executor = ejecutor)

        viewModel.sendMessage("primera")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        // Se cancela el turno anterior…
        viewModel.stopActions()
        gate.countDown()
        assertTrue(fake.finished.await(3, TimeUnit.SECONDS))

        // …y un turno nuevo funciona con normalidad.
        viewModel.sendMessage("segunda")
        val copia = synchronized(hilos) { hilos.toList() }
        for (hilo in copia) hilo.join(5_000)
        for (hilo in copia) assertFalse("Tarea sin terminar", hilo.isAlive)

        // Solo la respuesta del turno nuevo se publica: el turno
        // cancelado no hereda la cancelación ni deja resultados.
        val respuestas = viewModel.messages.filter { it.author == ChatAuthor.CAPRI }
        assertEquals(2, respuestas.size)
        assertEquals("nueva ok", respuestas.last().text)
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuestas.last().origin)
        assertTrue(viewModel.messages.none { it.text.contains("antigua") })
    }

    // ---------------------------------------------------------------
    // Utilidades
    // ---------------------------------------------------------------

    private fun awaitReplies(viewModel: CapriChatViewModel, expectedCapri: Int) {
        val limite = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < limite) {
            val capri = viewModel.messages.count { it.author == ChatAuthor.CAPRI }
            if (capri >= expectedCapri) return
            Thread.sleep(10)
        }
        assertEquals(
            "respuestas de Capri esperadas",
            expectedCapri,
            viewModel.messages.count { it.author == ChatAuthor.CAPRI }
        )
    }

    /** Margen para que un resultado tardío intente publicarse. */
    private fun settle() {
        Thread.sleep(200)
    }

    /** Espera el latch sin rendirse ante interrupciones. */
    private fun esperar(latch: CountDownLatch) {
        var listo = false
        while (!listo) {
            try {
                latch.await()
                listo = true
            } catch (_: InterruptedException) {
                // La cancelación del turno interrumpe el hilo; la
                // costura espera igualmente hasta la liberación.
            }
        }
    }

    /** Cliente guionizado: devuelve los resultados en orden. */
    private class ScriptedClient(vararg resultados: AiResult) : CapriAiClient {
        private val cola = ArrayDeque(resultados.toList())
        val requests = mutableListOf<AiRequest>()

        override fun ask(request: AiRequest): AiResult {
            requests.add(request)
            return cola.removeFirst()
        }
    }

    /** Cliente cuya primera llamada espera la señal (gate). */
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
                // Devuelve el resultado igualmente: la protección
                // contra resultados antiguos debe estar en la capa
                // de orquestación, no en el cliente.
            }
            finished.countDown()
            return resultado
        }
    }

    /** Cliente con la primera llamada señalada y la segunda inmediata. */
    private class FirstGatedClient(
        private val gate: CountDownLatch,
        private val first: AiResult,
        private val second: AiResult
    ) : CapriAiClient {
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        private val calls = AtomicInteger(0)

        override fun ask(request: AiRequest): AiResult {
            val numero = calls.incrementAndGet()
            return if (numero == 1) {
                started.countDown()
                try {
                    gate.await()
                } catch (_: InterruptedException) {
                }
                finished.countDown()
                first
            } else {
                second
            }
        }
    }
}
