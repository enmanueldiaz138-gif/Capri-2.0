
package com.capri.assistant.ai

import com.capri.assistant.CapriChatViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Carreras de revocación del consentimiento externo (corrección
 * de la auditoría de la Etapa 5).
 *
 * Reproduce de forma DETERMINISTA, con costuras de sincronización
 * y un servidor HTTP real de prueba, los huecos entre la
 * comprobación del consentimiento y la transmisión:
 *
 * 1. Revocación antes de registrar la conexión.
 * 2. Revocación durante el registro de la conexión.
 * 3. Revocación durante el envío.
 * 4. Nueva solicitud después de revocar.
 * 5. Cero transmisiones nuevas después de la revocación.
 */
class ConsentRevocationRaceTest {

    private val workers = mutableListOf<RaceWorker>()

    @After
    fun tearDown() {
        workers.forEach { it.close() }
        workers.clear()
    }

    // ---------------------------------------------------------------
    // 1. Revocación antes de registrar la conexión
    // ---------------------------------------------------------------

    @Test
    fun revocacionAntesDeRegistrarLaConexionNoTransmiteNada() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val enGuardia = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookAfterGuard = {
            enGuardia.countDown()
            liberar.await()
        }

        val (hilo, resultado) = lanzarAsk(gated)

        assertTrue(enGuardia.await(3, TimeUnit.SECONDS))
        // La revocación COMPLETA ocurre antes de que la llamada
        // registre conexión alguna.
        gated.revoke()
        liberar.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        assertTrue(
            "Debía terminar en cancelación, llegó: ${resultado.get()}",
            resultado.get() is CancellationException
        )
        // Nunca llegó nada al servidor: ni conexión ni cuerpo.
        assertEquals(0, worker.accepted)
    }

    // ---------------------------------------------------------------
    // 2. Revocación durante el registro de la conexión
    // ---------------------------------------------------------------

    @Test
    fun revocacionDuranteElRegistroDeLaConexionNoTransmiteNada() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val registrando = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookAfterRegister = {
            registrando.countDown()
            liberar.await()
        }

        val (hilo, resultado) = lanzarAsk(gated)

        assertTrue(registrando.await(3, TimeUnit.SECONDS))
        // La llamada ya está registrada; la revocación debe
        // cancelarla y además abortar antes de escribir.
        gated.revoke()
        liberar.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        assertTrue(
            "Debía terminar en cancelación, llegó: ${resultado.get()}",
            resultado.get() is CancellationException
        )
        assertEquals(0, worker.accepted)
    }

    // ---------------------------------------------------------------
    // 3. Revocación durante el envío
    // ---------------------------------------------------------------

    @Test
    fun revocacionDuranteElEnvioCancelaSinFalsoExito() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val enviando = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookDuringWrite = {
            enviando.countDown()
            liberar.await()
        }

        val (hilo, resultado) = lanzarAsk(gated)

        assertTrue(enviando.await(3, TimeUnit.SECONDS))
        // La transmisión ya empezó (mitad del cuerpo escrita):
        // la revocación debe cancelarla "cuando sea técnicamente
        // posible" y nunca convertirse en éxito, error de red ni
        // respuesta publicable.
        gated.revoke()
        liberar.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        val value = resultado.get()
        assertTrue(
            "Debía terminar en cancelación, llegó: $value",
            value is CancellationException
        )
        assertFalse(value is AiResult)
    }

    // ---------------------------------------------------------------
    // 3b. Ventana residual de la auditoría: revocación entre la
    //     comprobación de cancelación y la apertura del outputStream
    // ---------------------------------------------------------------

    @Test
    fun revocacionAntesDeAbrirElOutputStreamNoTransmiteElCuerpo() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val enVentana = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookBeforeStream = {
            enVentana.countDown()
            liberar.await()
        }

        val (hilo, resultado) = lanzarAsk(gated)

        assertTrue(enVentana.await(3, TimeUnit.SECONDS))
        // La comprobación previa al envío YA pasó y la llamada está
        // registrada: es exactamente la ventana residual de la
        // auditoría (check → apertura del outputStream). La
        // revocación completa debe impedir que el cuerpo se envíe.
        gated.revoke()
        liberar.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        assertTrue(
            "Debía terminar en cancelación, llegó: ${resultado.get()}",
            resultado.get() is CancellationException
        )
        assertEquals(0, worker.accepted)
        assertTrue(
            "El cuerpo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("hola") }
        )
        // Sin estado obsoleto tras la cancelación.
        assertTrue(gated.lastOutcome is ExternalOutcome.Cancelled)
    }

    // ---------------------------------------------------------------
    // 3c. Revocación inmediatamente antes de escribir el cuerpo
    //     (conexión ya abierta, cuerpo aún intacto)
    // ---------------------------------------------------------------

    @Test
    fun revocacionInmediatamenteAntesDeEscribirNoTransmiteElCuerpo() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val antesDeEscribir = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookBeforeWrite = {
            antesDeEscribir.countDown()
            liberar.await()
        }

        val (hilo, resultado) = lanzarAsk(gated)

        assertTrue(antesDeEscribir.await(3, TimeUnit.SECONDS))
        // La conexión YA se abrió (a lo sumo salieron cabeceras),
        // pero el cuerpo aún no se escribe: revocar aquí debe
        // impedir que el mensaje llegue al servidor.
        gated.revoke()
        liberar.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        val value = resultado.get()
        assertTrue(
            "Debía terminar en cancelación, llegó: $value",
            value is CancellationException
        )
        assertFalse(value is AiResult)
        assertTrue(worker.bodyProcessed.await(3, TimeUnit.SECONDS))
        assertTrue(
            "El cuerpo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("hola") }
        )
    }

    // ---------------------------------------------------------------
    // 4. Nueva solicitud después de revocar
    // ---------------------------------------------------------------

    @Test
    fun unaSolicitudNuevaDespuesDeRevocarSeBloquea() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()
        gated.revoke()

        val resultado = gated.ask(AiRequest(message = "después de revocar"))

        assertTrue(resultado is AiResult.InvalidResponse)
        assertTrue(gated.lastOutcome is ExternalOutcome.Blocked)
        assertEquals(0, worker.accepted)
    }

    // ---------------------------------------------------------------
    // 5. Cero transmisiones nuevas después de la revocación
    // ---------------------------------------------------------------

    @Test
    fun trasRevocarNoSeTransmiteNingunaSolicitudNueva() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()
        gated.revoke()

        repeat(5) { indice ->
            val resultado = gated.ask(AiRequest(message = "intento $indice"))
            assertTrue(resultado is AiResult.InvalidResponse)
        }

        assertEquals(0, worker.accepted)
        assertTrue(worker.capturedBodies.isEmpty())
    }

    // ---------------------------------------------------------------
    // 6. Nivel ViewModel: una respuesta cancelada jamás se publica
    //    (protección de generación intacta en la ventana residual)
    // ---------------------------------------------------------------

    @Test
    fun revocarDuranteLaVentanaResidualNoPublicaNada() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            val tarea = runnable as FutureTask<*>
            hiloRespuesta = Thread(tarea, "capri-reply").apply { start() }
        }
        val viewModel = CapriChatViewModel(
            aiClientOverride = client,
            executor = ejecutor
        )
        viewModel.grantExternalConsent()

        val enVentana = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookBeforeStream = {
            enVentana.countDown()
            liberar.await()
        }

        viewModel.sendMessage("hola")
        assertTrue(enVentana.await(3, TimeUnit.SECONDS))
        // Revocación con la solicitud iniciada pero antes de abrir la
        // transmisión: la ventana residual de la auditoría.
        viewModel.revokeExternalConsent()
        liberar.countDown()
        val hilo = hiloRespuesta!!
        hilo.join(5_000)

        assertFalse("La generación debía terminar", hilo.isAlive)
        // Ninguna respuesta cancelada se publica jamás: solo quedan
        // el saludo y el mensaje del usuario, sin origen de motor.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin == CapriReplyOrigin.AI_ENGINE })
        assertTrue(viewModel.messages.none { it.origin == CapriReplyOrigin.LOCAL_ENGINE })
        // Y el cuerpo del mensaje no llegó al servidor.
        assertEquals(0, worker.accepted)
    }

    // ---------------------------------------------------------------
    // 7. PERMISO DE INICIO DE ESCRITURA — la revocación gana el
    //    permiso antes de autorizar el inicio de escritura
    // ---------------------------------------------------------------

    @Test
    fun revocacionAntesDeAutorizarElInicioDeEscrituraNoEscribeElCuerpo() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val enVentana = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        var inicioDeEscrituraAlcanzado = false
        client.testHookBeforeWriteAuthorize = {
            enVentana.countDown()
            esperar(liberar)
        }
        client.testHookAfterWriteAuthorize = { inicioDeEscrituraAlcanzado = true }

        val (hilo, resultado) = lanzarAsk(gated)

        assertTrue(enVentana.await(3, TimeUnit.SECONDS))
        // La revocación GANA la carrera por el permiso de inicio de
        // escritura: la solicitud está detenida en la ventana exacta
        // entre la última comprobación y el inicio de la escritura.
        gated.revoke()
        liberar.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        assertTrue(
            "Debía terminar en cancelación, llegó: ${resultado.get()}",
            resultado.get() is CancellationException
        )
        assertFalse(
            "El inicio de escritura jamás debía autorizarse",
            inicioDeEscrituraAlcanzado
        )
        assertTrue(worker.bodyProcessed.await(3, TimeUnit.SECONDS))
        assertTrue(
            "El cuerpo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("hola") }
        )
        assertTrue(gated.lastOutcome is ExternalOutcome.Cancelled)
    }

    // ---------------------------------------------------------------
    // 8. Misma ventana, nivel ViewModel: nada se publica
    // ---------------------------------------------------------------

    @Test
    fun revocacionAntesDeAutorizarElInicioDeEscrituraNoPublicaNada() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            val tarea = runnable as FutureTask<*>
            hiloRespuesta = Thread(tarea, "capri-reply").apply { start() }
        }
        val viewModel = CapriChatViewModel(
            aiClientOverride = client,
            executor = ejecutor
        )
        viewModel.grantExternalConsent()

        val enVentana = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookBeforeWriteAuthorize = {
            enVentana.countDown()
            esperar(liberar)
        }

        viewModel.sendMessage("hola")
        assertTrue(enVentana.await(3, TimeUnit.SECONDS))
        viewModel.revokeExternalConsent()
        liberar.countDown()
        val hilo = hiloRespuesta!!
        hilo.join(5_000)

        assertFalse("La generación debía terminar", hilo.isAlive)
        // Ninguna respuesta cancelada se publica jamás.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin != null })
    }

    // ---------------------------------------------------------------
    // 9. Orden contrario: el inicio de escritura obtiene el permiso
    //    PRIMERO y la revocación llega DESPUÉS
    // ---------------------------------------------------------------

    @Test
    fun revocacionTrasAutorizarElInicioDeEscrituraSolicitaCancelacionYNoPublica() {
        val worker = worker()
        // readTimeout corto: tras ganar el inicio de escritura, la
        // revocación cancela en vuelo y el escritor no debe retener
        // la JVM esperando una respuesta imposible.
        val client = CapriHttpClient(
            "http://127.0.0.1:${worker.port}",
            integrity = FakeIntegrity(),
            readTimeoutMs = 500
        )
        val tareas = mutableListOf<FutureTask<*>>()
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            val tarea = runnable as FutureTask<*>
            tareas.add(tarea)
            hiloRespuesta = Thread(tarea, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = CapriChatViewModel(
            aiClientOverride = client,
            executor = ejecutor
        )
        viewModel.grantExternalConsent()

        val enVentana = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        client.testHookAfterWriteAuthorize = {
            // El inicio de escritura YA fue autorizado (ganó el orden).
            enVentana.countDown()
            esperar(liberar)
        }

        viewModel.sendMessage("hola")
        assertTrue(enVentana.await(3, TimeUnit.SECONDS))
        // La revocación llega DESPUÉS: la cancelación se solicita
        // sobre la solicitud en curso (mecanismo existente).
        viewModel.revokeExternalConsent()
        assertTrue(
            "La cancelación debía solicitarse sobre la tarea en curso",
            tareas.single().isCancelled
        )
        liberar.countDown()
        hiloRespuesta!!.join(5_000)

        // Y ninguna respuesta obsoleta se publica jamás.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin != null })
    }

    // ---------------------------------------------------------------
    // 10. CASO A — la revocación gana con la cancelación del cliente
    //     TODAVÍA incompleta (la ventana entre los dos componentes)
    // ---------------------------------------------------------------

    @Test
    fun revocacionConCancelacionIncompletaRechazaLaAutorizacionDeEscritura() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val escritorEnVentana = CountDownLatch(1)
        val liberarEscritor = CountDownLatch(1)
        val consentCambiado = CountDownLatch(1)
        val liberarRevocacion = CountDownLatch(1)
        var autorizacionConcedida = false
        client.testHookBeforeWriteAuthorize = {
            escritorEnVentana.countDown()
            esperar(liberarEscritor)
        }
        client.testHookAfterWriteAuthorize = { autorizacionConcedida = true }
        client.coordinator.testHookAfterConsentChange = {
            consentCambiado.countDown()
            esperar(liberarRevocacion)
        }

        val (hilo, resultado) = lanzarAsk(gated)
        assertTrue(escritorEnVentana.await(3, TimeUnit.SECONDS))

        // La revocación cambia el consentimiento y se DETIENE antes
        // de completar la cancelación del cliente (cancelPending).
        val revocador = Thread({ gated.revoke() }, "Test revoke").apply {
            isDaemon = true
            start()
        }
        assertTrue(consentCambiado.await(3, TimeUnit.SECONDS))

        // El inicio de escritura intenta autorizarse EN esa ventana:
        // debe rechazarse aunque cancelPending() no haya corrido.
        liberarEscritor.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        assertTrue(
            "Debía terminar en cancelación, llegó: ${resultado.get()}",
            resultado.get() is CancellationException
        )
        assertFalse(
            "La autorización de escritura debía rechazarse",
            autorizacionConcedida
        )

        // La revocación completa su cancelación del cliente.
        liberarRevocacion.countDown()
        revocador.join(5_000)
        assertFalse(revocador.isAlive)

        assertTrue(worker.bodyProcessed.await(3, TimeUnit.SECONDS))
        assertTrue(
            "El cuerpo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("hola") }
        )
        assertTrue(gated.lastOutcome is ExternalOutcome.Cancelled)
    }

    // ---------------------------------------------------------------
    // 11. CASO A, nivel ViewModel: ninguna respuesta se publica
    // ---------------------------------------------------------------

    @Test
    fun revocacionConCancelacionIncompletaNoPublicaNada() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            val tarea = runnable as FutureTask<*>
            hiloRespuesta = Thread(tarea, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = CapriChatViewModel(
            aiClientOverride = client,
            executor = ejecutor
        )
        viewModel.grantExternalConsent()

        val escritorEnVentana = CountDownLatch(1)
        val liberarEscritor = CountDownLatch(1)
        val consentCambiado = CountDownLatch(1)
        val liberarRevocacion = CountDownLatch(1)
        var autorizacionConcedida = false
        client.testHookBeforeWriteAuthorize = {
            escritorEnVentana.countDown()
            esperar(liberarEscritor)
        }
        client.testHookAfterWriteAuthorize = { autorizacionConcedida = true }
        client.coordinator.testHookAfterConsentChange = {
            consentCambiado.countDown()
            esperar(liberarRevocacion)
        }

        viewModel.sendMessage("hola")
        assertTrue(escritorEnVentana.await(3, TimeUnit.SECONDS))

        val revocador = Thread({
            viewModel.revokeExternalConsent()
        }, "Test revoke").apply { isDaemon = true; start() }
        assertTrue(consentCambiado.await(3, TimeUnit.SECONDS))

        liberarEscritor.countDown()
        val hilo = hiloRespuesta!!
        hilo.join(5_000)

        assertFalse("La generación debía terminar", hilo.isAlive)
        assertFalse(
            "La autorización de escritura debía rechazarse",
            autorizacionConcedida
        )

        liberarRevocacion.countDown()
        revocador.join(5_000)
        assertFalse(revocador.isAlive)

        // Ninguna respuesta (cancelada u obsoleta) se publica jamás.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin != null })
    }

    // ---------------------------------------------------------------
    // 12. CASO C — concurrencia repetida de ambas intercalaciones
    // ---------------------------------------------------------------

    @Test
    fun ambasIntercalacionesEnRepeticionMantienenLasGarantias() {
        val worker = worker()
        repeat(10) {
            // --- Caso A: gana la revocación (cancelación incompleta) ---
            val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
            val gated = ConsentGatedClient(client)
            gated.grant()

            val escritorEnVentana = CountDownLatch(1)
            val liberarEscritor = CountDownLatch(1)
            val consentCambiado = CountDownLatch(1)
            val liberarRevocacion = CountDownLatch(1)
            var autorizacionConcedida = false
            client.testHookBeforeWriteAuthorize = {
                escritorEnVentana.countDown()
                esperar(liberarEscritor)
            }
            client.testHookAfterWriteAuthorize = { autorizacionConcedida = true }
            client.coordinator.testHookAfterConsentChange = {
                consentCambiado.countDown()
                esperar(liberarRevocacion)
            }

            val (hilo, resultado) = lanzarAsk(gated)
            assertTrue(escritorEnVentana.await(3, TimeUnit.SECONDS))
            val revocador = Thread({ gated.revoke() }, "Test revoke").apply {
                isDaemon = true
                start()
            }
            assertTrue(consentCambiado.await(3, TimeUnit.SECONDS))
            liberarEscritor.countDown()
            hilo.join(5_000)
            assertFalse(hilo.isAlive)
            assertTrue(resultado.get() is CancellationException)
            assertFalse(autorizacionConcedida)
            liberarRevocacion.countDown()
            revocador.join(5_000)
            assertFalse(revocador.isAlive)

            // --- Caso B: gana la autorización; revocación posterior ---
            val clientB = CapriHttpClient(
                "http://127.0.0.1:${worker.port}",
                integrity = FakeIntegrity(),
                readTimeoutMs = 250
            )
            val gatedB = ConsentGatedClient(clientB)
            gatedB.grant()
            val autorizado = CountDownLatch(1)
            val liberarB = CountDownLatch(1)
            clientB.testHookAfterWriteAuthorize = {
                autorizado.countDown()
                esperar(liberarB)
            }

            val (hiloB, resultadoB) = lanzarAsk(gatedB)
            assertTrue(autorizado.await(3, TimeUnit.SECONDS))
            val revocadorB = Thread({ gatedB.revoke() }, "Test revoke").apply {
                isDaemon = true
                start()
            }
            revocadorB.join(5_000)
            // La cancelación se solicitó sobre la petición en curso.
            assertFalse(revocadorB.isAlive)
            liberarB.countDown()
            hiloB.join(5_000)
            assertFalse(hiloB.isAlive)
            val valor = resultadoB.get()
            // La cancelación jamás se convierte en error de red: o es
            // cancelación real, o un éxito que la guardia de generación
            // del ViewModel descartaría igualmente.
            assertTrue(
                "Resultado inesperado en el caso B: $valor",
                valor is CancellationException || valor is AiResult.Success
            )
        }
    }

    // ---------------------------------------------------------------
    // 13. CASO A — revocación y NUEVA concesión durante la solicitud:
    //     el boleto antiguo nunca se rehabilita
    // ---------------------------------------------------------------

    @Test
    fun revocacionYReconcesionNoRehabilitanLaSolicitudAntigua() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        val gated = ConsentGatedClient(client)
        gated.grant()

        val escritorEnVentana = CountDownLatch(1)
        val liberarEscritor = CountDownLatch(1)
        val consentCambiado = CountDownLatch(1)
        val liberarRevocacion = CountDownLatch(1)
        var autorizacionConcedida = false
        client.testHookBeforeWriteAuthorize = {
            escritorEnVentana.countDown()
            esperar(liberarEscritor)
        }
        client.testHookAfterWriteAuthorize = { autorizacionConcedida = true }
        client.coordinator.testHookAfterConsentChange = {
            consentCambiado.countDown()
            esperar(liberarRevocacion)
        }

        val (hilo, resultado) = lanzarAsk(gated)
        assertTrue(escritorEnVentana.await(3, TimeUnit.SECONDS))

        // La revocación invalida el boleto (epoch++) y se DETIENE
        // antes de completar cancelPending().
        val revocador = Thread({ gated.revoke() }, "Test revoke").apply {
            isDaemon = true
            start()
        }
        assertTrue(consentCambiado.await(3, TimeUnit.SECONDS))

        // NUEVA concesión antes de completar la cancelación del
        // cliente: el estado global vuelve a estar concedido…
        gated.grant()
        assertTrue(gated.isGranted())

        // …pero la solicitud antigua intenta continuar con un boleto
        // OBSOLETO: su autorización debe rechazarse (es la única vía
        // de rechazo posible aquí: cancelPending() no ha corrido y el
        // contador no ha cambiado).
        liberarEscritor.countDown()
        hilo.join(5_000)

        assertFalse("La llamada debía terminar", hilo.isAlive)
        assertTrue(
            "Debía terminar en cancelación, llegó: ${resultado.get()}",
            resultado.get() is CancellationException
        )
        assertFalse(
            "La autorización con boleto obsoleto debía rechazarse",
            autorizacionConcedida
        )

        liberarRevocacion.countDown()
        revocador.join(5_000)
        assertFalse(revocador.isAlive)

        assertTrue(worker.bodyProcessed.await(3, TimeUnit.SECONDS))
        assertTrue(
            "El cuerpo antiguo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("hola") }
        )
        assertTrue(gated.lastOutcome is ExternalOutcome.Cancelled)

        // CASO B: la nueva concesión permite una solicitud NUEVA con
        // boleto vigente — el motor externo no queda bloqueado.
        client.testHookBeforeWriteAuthorize = null
        client.testHookAfterWriteAuthorize = null
        val (hiloNueva, resultadoNueva) = lanzarAsk(gated)
        hiloNueva.join(5_000)
        assertFalse(hiloNueva.isAlive)
        assertTrue(
            "La solicitud nueva debía transmitirse: ${resultadoNueva.get()}",
            resultadoNueva.get() is AiResult.Success
        )
    }

    // ---------------------------------------------------------------
    // 14. CASO A, nivel ViewModel: ninguna respuesta obsoleta se
    //     publica tras revocar y conceder de nuevo
    // ---------------------------------------------------------------

    @Test
    fun revocacionYReconcesionNoPublicanRespuestasAntiguas() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            val tarea = runnable as FutureTask<*>
            hiloRespuesta = Thread(tarea, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = CapriChatViewModel(
            aiClientOverride = client,
            executor = ejecutor
        )
        viewModel.grantExternalConsent()

        val escritorEnVentana = CountDownLatch(1)
        val liberarEscritor = CountDownLatch(1)
        val consentCambiado = CountDownLatch(1)
        val liberarRevocacion = CountDownLatch(1)
        var autorizacionConcedida = false
        client.testHookBeforeWriteAuthorize = {
            escritorEnVentana.countDown()
            esperar(liberarEscritor)
        }
        client.testHookAfterWriteAuthorize = { autorizacionConcedida = true }
        client.coordinator.testHookAfterConsentChange = {
            consentCambiado.countDown()
            esperar(liberarRevocacion)
        }

        viewModel.sendMessage("hola")
        assertTrue(escritorEnVentana.await(3, TimeUnit.SECONDS))

        val revocador = Thread({
            viewModel.revokeExternalConsent()
        }, "Test revoke").apply { isDaemon = true; start() }
        assertTrue(consentCambiado.await(3, TimeUnit.SECONDS))

        // Nueva concesión con la revocación aún incompleta.
        viewModel.grantExternalConsent()
        assertTrue(viewModel.externalConsent.value)

        liberarEscritor.countDown()
        val hilo = hiloRespuesta!!
        hilo.join(5_000)

        assertFalse("La generación debía terminar", hilo.isAlive)
        assertFalse(
            "La autorización con boleto obsoleto debía rechazarse",
            autorizacionConcedida
        )

        liberarRevocacion.countDown()
        revocador.join(5_000)
        assertFalse(revocador.isAlive)

        // Ninguna respuesta obsoleta se publica jamás.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin != null })
    }

    // ---------------------------------------------------------------
    // 15. CASO D — revocar y conceder de nuevo, en repetición
    // ---------------------------------------------------------------

    @Test
    fun revocarYConcederEnRepeticionMantieneLosBoletosInvalidos() {
        val worker = worker()
        repeat(10) {
            val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
            val gated = ConsentGatedClient(client)
            gated.grant()

            val escritorEnVentana = CountDownLatch(1)
            val liberarEscritor = CountDownLatch(1)
            val consentCambiado = CountDownLatch(1)
            val liberarRevocacion = CountDownLatch(1)
            var autorizacionConcedida = false
            client.testHookBeforeWriteAuthorize = {
                escritorEnVentana.countDown()
                esperar(liberarEscritor)
            }
            client.testHookAfterWriteAuthorize = { autorizacionConcedida = true }
            client.coordinator.testHookAfterConsentChange = {
                consentCambiado.countDown()
                esperar(liberarRevocacion)
            }

            val (hilo, resultado) = lanzarAsk(gated)
            assertTrue(escritorEnVentana.await(3, TimeUnit.SECONDS))
            val revocador = Thread({ gated.revoke() }, "Test revoke").apply {
                isDaemon = true
                start()
            }
            assertTrue(consentCambiado.await(3, TimeUnit.SECONDS))
            gated.grant()
            liberarEscritor.countDown()
            hilo.join(5_000)
            assertFalse(hilo.isAlive)
            assertTrue(resultado.get() is CancellationException)
            assertFalse(autorizacionConcedida)
            liberarRevocacion.countDown()
            revocador.join(5_000)
            assertFalse(revocador.isAlive)
        }
        assertTrue(worker.capturedBodies.none { it.contains("hola") })
    }

    // ---------------------------------------------------------------
    // 16. CASO B — STOP después de validar la generación y antes de
    //     entrar al gate: la solicitud jamás se inicia
    // ---------------------------------------------------------------

    @Test
    fun stopDespuesDeValidarYAntesDelGateNoTransmiteElCuerpo() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            hiloRespuesta = Thread(runnable, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = CapriChatViewModel(aiClientOverride = client, executor = ejecutor)
        viewModel.grantExternalConsent()

        // Costura DESPUÉS de validar la generación e inmediatamente
        // antes de entrar al gate de consentimiento.
        val enCostura = CountDownLatch(1)
        val liberarCostura = CountDownLatch(1)
        viewModel.testHookBeforeGateEntry = {
            enCostura.countDown()
            esperar(liberarCostura)
        }

        viewModel.sendMessage("hola")
        assertTrue(enCostura.await(3, TimeUnit.SECONDS))

        // STOP completo (turno cancelado + cancelación del cliente)
        // con la tarea aún ANTES del gate.
        viewModel.stopActions()
        liberarCostura.countDown()

        val hilo = hiloRespuesta!!
        hilo.join(5_000)
        assertFalse("La tarea debía terminar", hilo.isAlive)

        // La solicitud jamás se transmitió y nada se publicó.
        assertTrue(
            "El cuerpo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("hola") }
        )
        assertEquals(2, viewModel.messages.size)
    }

    // ---------------------------------------------------------------
    // 17. CASO E — STOP en las dos ventanas, en repetición
    // ---------------------------------------------------------------

    @Test
    fun stopEnLasDosVentanasEnRepeticionNuncaIniciaLaTransmision() {
        val worker = worker()
        repeat(20) { iteracion ->
            val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
            var hiloRespuesta: Thread? = null
            val ejecutor = Executor { runnable ->
                hiloRespuesta = Thread(runnable, "capri-reply").apply {
                    isDaemon = true
                    start()
                }
            }
            val viewModel = CapriChatViewModel(aiClientOverride = client, executor = ejecutor)
            viewModel.grantExternalConsent()

            val enCostura = CountDownLatch(1)
            val liberarCostura = CountDownLatch(1)
            if (iteracion % 2 == 0) {
                // Ventana ANTES de validar la generación (Caso A).
                viewModel.testHookBeforeExternalRequest = {
                    enCostura.countDown()
                    esperar(liberarCostura)
                }
            } else {
                // Ventana DESPUÉS de validar y antes del gate (Caso B).
                viewModel.testHookBeforeGateEntry = {
                    enCostura.countDown()
                    esperar(liberarCostura)
                }
            }

            viewModel.sendMessage("hola")
            assertTrue(enCostura.await(3, TimeUnit.SECONDS))
            viewModel.stopActions()
            liberarCostura.countDown()
            val hilo = hiloRespuesta!!
            hilo.join(5_000)
            assertFalse("La tarea debía terminar (iteración $iteracion)", hilo.isAlive)
            assertEquals(2, viewModel.messages.size)
        }
        assertTrue(worker.capturedBodies.none { it.contains("hola") })
    }

    // ---------------------------------------------------------------
    // 18. CASO F — STOP entre la invalidación del turno y la marca
    //     de cancelación: el inicio de escritura jamás se autoriza
    // ---------------------------------------------------------------

    @Test
    fun stopEntreInvalidacionYMarcaNoAutorizaElInicioDeEscritura() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
        var hiloRespuesta: Thread? = null
        val ejecutor = Executor { runnable ->
            hiloRespuesta = Thread(runnable, "capri-reply").apply {
                isDaemon = true
                start()
            }
        }
        val viewModel = CapriChatViewModel(aiClientOverride = client, executor = ejecutor)
        viewModel.grantExternalConsent()

        // (1-2) La solicitud supera la precondición, captura el
        // contador y se PAUSA justo antes del permiso de escritura.
        val enEscritura = CountDownLatch(1)
        val liberarEscritura = CountDownLatch(1)
        val autorizado = CountDownLatch(1)
        client.testHookBeforeWriteAuthorize = {
            enEscritura.countDown()
            esperar(liberarEscritura)
        }
        client.testHookAfterWriteAuthorize = { autorizado.countDown() }

        viewModel.sendMessage("hola")
        assertTrue(enEscritura.await(3, TimeUnit.SECONDS))

        // (3) STOP invalida la generación y se DETIENE en la
        // entrada de markPendingCancels(): la marca de cancelación
        // del cliente todavía NO se ha registrado. En la
        // implementación correcta este punto se alcanza RETENIENDO
        // el monitor compartido.
        val enMarca = CountDownLatch(1)
        val liberarMarca = CountDownLatch(1)
        client.testHookBeforeMarkCancels = {
            enMarca.countDown()
            esperar(liberarMarca)
        }
        val hiloStop = Thread({ viewModel.stopActions() }, "Test stop").apply {
            isDaemon = true
            start()
        }
        assertTrue(enMarca.await(3, TimeUnit.SECONDS))

        // (4) Se libera la solicitud con la marca aún pendiente:
        // NO debe poder autorizar el inicio de escritura.
        liberarEscritura.countDown()
        assertFalse(
            "La solicitud autorizó el inicio de escritura con el " +
                "turno ya invalidado y la marca pendiente",
            autorizado.await(1, TimeUnit.SECONDS)
        )

        // STOP completa la marca y ejecuta las desconexiones
        // fuera de todo lock.
        liberarMarca.countDown()
        hiloStop.join(5_000)
        assertFalse(hiloStop.isAlive)

        val hilo = hiloRespuesta!!
        hilo.join(5_000)
        assertFalse(hilo.isAlive)

        // (5) El servidor no recibió el cuerpo: ninguna captura
        // contiene el mensaje de la solicitud cancelada (la conexión
        // abortada puede registrar una captura vacía).
        assertTrue(
            "El cuerpo no debía llegar al servidor",
            worker.capturedBodies.none { it.contains("\"message\":\"hola\"") }
        )
        assertEquals(2, viewModel.messages.size)

        // (6) Una solicitud nueva después de STOP funciona con
        // normalidad: el motor no queda bloqueado.
        client.testHookBeforeWriteAuthorize = null
        client.testHookAfterWriteAuthorize = null
        client.testHookBeforeMarkCancels = null
        viewModel.sendMessage("nueva")
        val hiloNueva = hiloRespuesta!!
        hiloNueva.join(5_000)
        assertFalse(hiloNueva.isAlive)
        assertEquals(4, viewModel.messages.size)
        assertEquals("ok", viewModel.messages.last().text)
        assertEquals(CapriReplyOrigin.AI_ENGINE, viewModel.messages.last().origin)
        // Solo la solicitud nueva transmitió su mensaje (el texto
        // "hola" puede viajar en el historial de la nueva petición,
        // nunca como mensaje transmitido antes de tiempo).
        assertEquals(1, worker.capturedBodies.count { it.isNotEmpty() })
        assertTrue(
            "La solicitud nueva debía transmitir su mensaje",
            worker.capturedBodies.any { it.contains("\"message\":\"nueva\"") }
        )
    }

    // ---------------------------------------------------------------
    // 19. CASO F, en repetición: la carrera entre la invalidación y
    //     la marca nunca autoriza la escritura
    // ---------------------------------------------------------------

    @Test
    fun laCarreraInvalidacionMarcaEnRepeticionNuncaAutorizaLaEscritura() {
        val worker = worker()
        repeat(20) { iteracion ->
            val client = CapriHttpClient("http://127.0.0.1:${worker.port}", integrity = FakeIntegrity())
            var hiloRespuesta: Thread? = null
            val ejecutor = Executor { runnable ->
                hiloRespuesta = Thread(runnable, "capri-reply").apply {
                    isDaemon = true
                    start()
                }
            }
            val viewModel = CapriChatViewModel(aiClientOverride = client, executor = ejecutor)
            viewModel.grantExternalConsent()

            val enEscritura = CountDownLatch(1)
            val liberarEscritura = CountDownLatch(1)
            val autorizado = CountDownLatch(1)
            client.testHookBeforeWriteAuthorize = {
                enEscritura.countDown()
                esperar(liberarEscritura)
            }
            client.testHookAfterWriteAuthorize = { autorizado.countDown() }

            viewModel.sendMessage("hola")
            assertTrue(enEscritura.await(3, TimeUnit.SECONDS))

            val enMarca = CountDownLatch(1)
            val liberarMarca = CountDownLatch(1)
            client.testHookBeforeMarkCancels = {
                enMarca.countDown()
                esperar(liberarMarca)
            }
            val hiloStop = Thread({ viewModel.stopActions() }, "Test stop").apply {
                isDaemon = true
                start()
            }
            assertTrue(enMarca.await(3, TimeUnit.SECONDS))

            liberarEscritura.countDown()
            assertFalse(
                "Escritura autorizada con marca pendiente " +
                    "(iteración $iteracion)",
                autorizado.await(300, TimeUnit.MILLISECONDS)
            )

            liberarMarca.countDown()
            hiloStop.join(5_000)
            val hilo = hiloRespuesta!!
            hilo.join(5_000)
            assertFalse("Tarea sin terminar (iteración $iteracion)", hilo.isAlive)
            assertEquals(2, viewModel.messages.size)
        }
        assertTrue(
            worker.capturedBodies.none { it.contains("\"message\":\"hola\"") }
        )
    }

    // ---------------------------------------------------------------
    // Utilidades
    // ---------------------------------------------------------------

    /**
     * Espera un latch sin interrupciones: las cancelaciones del
     * ViewModel (interrupt) no deben sesgar la ventana de la carrera.
     */
    private fun esperar(latch: CountDownLatch) {
        while (true) {
            try {
                latch.await()
                return
            } catch (_: InterruptedException) {
                // continuar esperando
            }
        }
    }

    private fun lanzarAsk(gated: ConsentGatedClient): Pair<Thread, AtomicReference<Any?>> {
        val resultado = AtomicReference<Any?>()
        val hilo = Thread({
            try {
                resultado.set(gated.ask(AiRequest(message = "hola")))
            } catch (error: Throwable) {
                resultado.set(error)
            }
        }, "Test worker")
        hilo.start()
        return hilo to resultado
    }

    private fun worker(): RaceWorker {
        val worker = RaceWorker()
        workers.add(worker)
        worker.start()
        return worker
    }

    /** Servidor HTTP mínimo: cuenta conexiones y guarda cuerpos. */
    private class RaceWorker : Closeable {

        private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort

        @Volatile var accepted: Int = 0
        val capturedBodies = mutableListOf<String>()

        /** Señala cuando el servidor terminó de leer lo que llegó. */
        val bodyProcessed = CountDownLatch(1)

        fun start() {
            val hilo = Thread {
                try {
                    while (true) {
                        server.accept().use { socket -> manejar(socket) }
                    }
                } catch (_: Exception) {
                    // socket cerrado al terminar la prueba
                }
            }
            hilo.isDaemon = true
            hilo.start()
        }

        private fun manejar(socket: Socket) {
            accepted++
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val head = readHead(input)
            val lineas = head.split("\r\n")
            val length = lineas.drop(1)
                .firstOrNull { it.startsWith("Content-Length", ignoreCase = true) }
                ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
            val buffer = ByteArray(length)
            var leidos = 0
            while (leidos < length) {
                val n = input.read(buffer, leidos, length - leidos)
                if (n < 0) break
                leidos += n
            }
            synchronized(capturedBodies) {
                capturedBodies.add(String(buffer, 0, leidos, Charsets.UTF_8))
            }
            bodyProcessed.countDown()

            val cuerpo = "{\"reply\":\"ok\",\"model\":\"m\",\"origin\":\"grok\"}"
                .toByteArray(Charsets.UTF_8)
            val respuesta = StringBuilder()
            respuesta.append("HTTP/1.1 200 X\r\n")
            respuesta.append("Content-Type: application/json\r\n")
            respuesta.append("Content-Length: ").append(cuerpo.size).append("\r\n")
            respuesta.append("Connection: close\r\n\r\n")
            output.write(respuesta.toString().toByteArray(Charsets.ISO_8859_1))
            output.write(cuerpo)
            output.flush()
        }

        private fun readHead(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            var estado = 0
            while (true) {
                val b = input.read()
                if (b < 0) break
                bytes.write(b)
                estado = when {
                    estado == 0 && b == '\r'.code -> 1
                    estado == 1 && b == '\n'.code -> 2
                    estado == 2 && b == '\r'.code -> 3
                    estado == 3 && b == '\n'.code ->
                        return bytes.toString(Charsets.ISO_8859_1.name())
                    else -> 0
                }
            }
            return bytes.toString(Charsets.ISO_8859_1.name())
        }

        override fun close() {
            runCatching { server.close() }
        }
    }
}
