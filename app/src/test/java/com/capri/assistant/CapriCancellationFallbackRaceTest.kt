/**
 * PRUEBAS H5 — CANCELACIÓN ANDROID VS FALLBACK (Fases 2-3).
 *
 * Reproducción determinista de las carreras entre la cancelación de
 * solicitudes y el mecanismo de fallback de CAPRI, SIN esperas
 * temporales arbitrarias (latches, joins y ejecución síncrona).
 *
 * Candidatos investigados en la Fase 1 y corregidos (A″):
 *
 *  - D2 (huella huérfana): un turno cancelado u obsoleto cuyo
 *    cliente DEVUELVE un resultado (IA válida o error recuperable →
 *    fallback local) registraba su respuesta en el contexto de sesión
 *    sin llegar a publicarse. El texto nunca publicado quedaba como
 *    turno de Capri y viajaba en el `history` de la siguiente
 *    petición al motor externo. CORREGIDO con registro transaccional
 *    (A″): una respuesta entra en el contexto-historial si y solo si
 *    ha sido publicada.
 *  - D1 (endurecimiento de contrato): un cliente que lance una
 *    interrupción genérica (`InterruptedException`) en lugar de
 *    `CancellationException` es absorbido por `CapriCore` y cae al
 *    fallback local. Con el cliente real (CapriHttpClient) no ocurre
 *    (siempre mapea a CancellationException). Se DOCUMENTA el
 *    comportamiento actual; corrección pendiente de decisión.
 *
 * Resultados esperados tras la corrección A″ (todas en verde):
 *  - T1 y T4: la cancelación como CancellationException se propaga y
 *    no produce fallback.
 *  - T2 y T3: un resultado tardío tras cancelación no se publica ni
 *    contamina el historial siguiente (corregido).
 *  - T5: DOCUMENTA D1 (interrupción genérica → fallback) sin
 *    modificarlo.
 *  - T7a: si STOP gana antes del commit, no hay registro.
 *  - T7b: si la publicación gana, registro y publicación se completan
 *    antes de la invalidación (semántica transaccional A″).
 *  - T7c: si STOP gana entre commit y publicación, el registro
 *    pendiente se descarta y el historial queda limpio.
 */

package com.capri.assistant

import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.AiTurnAuthor
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.context.CapriContextManager
import com.capri.assistant.context.ContextType
import com.capri.assistant.core.CapriCore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class CapriCancellationFallbackRaceTest {

    private val direct = Executor { it.run() }

    @Before
    fun preparar() {
        CapriContextManager.clear()
    }

    @After
    fun limpiar() {
        CapriContextManager.clear()
    }

    // ---------------------------------------------------------------
    // T1 — Propagación de CancellationException a nivel de núcleo
    // ---------------------------------------------------------------

    @Test
    fun laCancelacionSePropagaDesdeElClienteHastaElLlamador() {
        val core = CapriCore(
            aiClient = ClienteQueLanza(
                CancellationException("turno cancelado")
            )
        )

        var lanzada: Throwable? = null
        try {
            core.generateReply("hola")
        } catch (t: Throwable) {
            lanzada = t
        }

        assertTrue(
            "la cancelación debía propagarse, no convertirse en fallback",
            lanzada is CancellationException
        )
        // La cancelación jamás deja una respuesta registrada en el
        // contexto de sesión.
        assertTrue(
            core.getContext().none { it.type == ContextType.CAPRI_RESPONSE }
        )
    }

    // ---------------------------------------------------------------
    // T2 — D2 (variante IA): resultado tardío tras cancelación
    // ---------------------------------------------------------------

    @Test
    fun unResultadoTardioTrasCancelarNoPublicaNiContaminaElHistorialSiguiente() {
        val gate = CountDownLatch(1)
        val fake = ClienteTardio(
            gate = gate,
            resultadoTardio = AiResult.Success("texto huerfano de la IA"),
            resultadoNuevo = AiResult.Success("respuesta nueva")
        )
        val hilos = mutableListOf<Thread>()
        val viewModel = vmAutorizado(fake, ejecutorCapturando(hilos))

        viewModel.sendMessage("primero")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        // Cancelación (STOP) mientras la solicitud está en vuelo.
        viewModel.stopActions()
        gate.countDown()
        assertTrue(fake.finished.await(3, TimeUnit.SECONDS))
        unir(hilos)

        // El resultado tardío JAMÁS se publica (solo saludo + usuario).
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.text == "texto huerfano de la IA" })
        assertTrue(viewModel.messages.none { it.origin == CapriReplyOrigin.LOCAL_ENGINE })

        // Un turno nuevo envía una petición cuyo historial NO debe
        // contener respuestas huérfanas del turno cancelado.
        viewModel.sendMessage("segundo")
        unir(hilos)

        val respuesta = viewModel.messages.last()
        assertEquals("respuesta nueva", respuesta.text)
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuesta.origin)

        assertEquals("una petición por turno", 2, fake.requests.size)
        val historial = fake.requests[1].history
        assertTrue(
            "el historial siguiente no debe contener la respuesta " +
                "huérfana del turno cancelado: $historial",
            historial.none { it.author == AiTurnAuthor.CAPRI }
        )
        assertEquals(
            listOf("primero"),
            historial.map { it.text }
        )
    }

    // ---------------------------------------------------------------
    // T3 — D2 (variante fallback): error recuperable tardío tras
    //      cancelación construye y registra un fallback huérfano
    // ---------------------------------------------------------------

    @Test
    fun unFallbackTardioTrasCancelarNoPublicaNiContaminaElHistorialSiguiente() {
        val gate = CountDownLatch(1)
        val fake = ClienteTardio(
            gate = gate,
            resultadoTardio = AiResult.NetworkError,
            resultadoNuevo = AiResult.Success("respuesta nueva")
        )
        val hilos = mutableListOf<Thread>()
        val viewModel = vmAutorizado(fake, ejecutorCapturando(hilos))

        viewModel.sendMessage("primero")
        assertTrue(fake.started.await(3, TimeUnit.SECONDS))

        viewModel.stopActions()
        gate.countDown()
        assertTrue(fake.finished.await(3, TimeUnit.SECONDS))
        unir(hilos)

        // La cancelación no debe publicar ni el error ni un fallback:
        // solo saludo + usuario.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin == CapriReplyOrigin.LOCAL_ENGINE })

        // Turno nuevo: el fallback local que se construyó para el
        // turno cancelado NO debe viajar como turno de Capri en el
        // historial de la petición siguiente.
        viewModel.sendMessage("segundo")
        unir(hilos)

        val respuesta = viewModel.messages.last()
        assertEquals("respuesta nueva", respuesta.text)

        assertEquals("una petición por turno", 2, fake.requests.size)
        val historial = fake.requests[1].history
        assertTrue(
            "el historial siguiente no debe contener el fallback " +
                "huérfano del turno cancelado: $historial",
            historial.none { it.author == AiTurnAuthor.CAPRI }
        )
        assertEquals(
            listOf("primero"),
            historial.map { it.text }
        )
    }

    // ---------------------------------------------------------------
    // T4 — Propagación en la ViewModel: la cancelación lanzada por
    //      el cliente no activa fallback ni deja huérfanos
    // ---------------------------------------------------------------

    @Test
    fun laCancelacionLanzadaPorElClienteNoActivaFallbackNiDejaHuerfanos() {
        val fake = ClienteQueLanzaPorTurno(
            primero = CancellationException("turno cancelado"),
            segundo = AiResult.Success("respuesta nueva")
        )
        val viewModel = vmAutorizado(fake, direct)

        viewModel.sendMessage("primero")

        // Sin respuesta: ni fallback ni texto del motor.
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.origin == CapriReplyOrigin.LOCAL_ENGINE })

        viewModel.sendMessage("segundo")

        val respuesta = viewModel.messages.last()
        assertEquals("respuesta nueva", respuesta.text)
        assertEquals(CapriReplyOrigin.AI_ENGINE, respuesta.origin)

        // La cancelación como excepción no deja huérfanos: el
        // historial siguiente solo conserva el turno del usuario.
        assertEquals("una petición por turno", 2, fake.requests.size)
        assertEquals(
            listOf("primero"),
            fake.requests[1].history.map { it.text }
        )
    }

    // ---------------------------------------------------------------
    // T5 — D1 (documentación, sin corrección): interrupción genérica
    //      del cliente absorbida como fallo → fallback local
    // ---------------------------------------------------------------

    @Test
    fun d1InterrupcionGenericaDelClienteHoyCaeAlFallbackLocal() {
        // D1: comportamiento ACTUAL documentado. El contrato literal
        // de CapriAiClient solo exceptúa CancellationException; una
        // InterruptedException genérica se trata como "excepción del
        // cliente" → respaldo local. Con el cliente real no ocurre
        // (CapriHttpClient siempre mapea la cancelación a
        // CancellationException). Corrección pendiente de decisión.
        val core = CapriCore(
            aiClient = ClienteQueLanza(InterruptedException("interrumpido"))
        )

        val turno = core.generateReply("hola")

        assertNotNull("hoy la interrupción genérica produce fallback", turno)
        assertEquals(CapriReplyOrigin.LOCAL_ENGINE, turno!!.origin)
        assertTrue(turno.replyText.isNotBlank())
    }

    // ---------------------------------------------------------------
    // T7 — Carrera determinista entre validación/registro e
    //      invalidación del turno (ambas ordenaciones posibles)
    // ---------------------------------------------------------------

    @Test
    fun siLaInvalidacionGanaLaRespuestaNoSeRegistra() {
        val fake = ClienteFijo(AiResult.Success("respuesta comprometida"))
        val hilos = mutableListOf<Thread>()
        val viewModel = vmAutorizado(fake, ejecutorCapturando(hilos))

        // Pausa FUERA de la sección crítica del commit, justo antes
        // de validar la vigencia: la invalidación llega primero.
        val antesDelCommit = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        viewModel.core.testHookBeforeReplyCommit = {
            antesDelCommit.countDown()
            esperar(liberar)
        }

        viewModel.sendMessage("primero")
        assertTrue(antesDelCommit.await(3, TimeUnit.SECONDS))

        // STOP con la tarea detenida ANTES del commit: la
        // invalidación del turno gana la carrera.
        viewModel.stopActions()
        liberar.countDown()
        unir(hilos)

        // La respuesta JAMÁS se registra en el contexto de sesión.
        assertTrue(
            viewModel.core.getContext().none {
                it.content == "respuesta comprometida"
            }
        )
        assertEquals(2, viewModel.messages.size)

        // Y el historial de la petición siguiente no contiene huérfanos.
        viewModel.core.testHookBeforeReplyCommit = null
        viewModel.sendMessage("segundo")
        unir(hilos)
        assertEquals(2, fake.requests.size)
        assertEquals(
            listOf("primero"),
            fake.requests[1].history.map { it.text }
        )
    }

    @Test
    fun siLaPublicacionGanaRegistroYPublicacionSeCompletanAntesDeStop() {
        val fake = ClienteFijo(
            AiResult.Success("respuesta comprometida"),
            AiResult.Success("respuesta nueva")
        )
        val hilos = mutableListOf<Thread>()
        val viewModel = vmAutorizado(fake, ejecutorCapturando(hilos))

        // Pausa DENTRO de la sección crítica de PUBLICACIÓN (monitor
        // del turno retenido, generación ya validada): la invalidación
        // de STOP queda encolada detrás del monitor.
        val enPublicacion = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        viewModel.testHookDuringPublish = {
            enPublicacion.countDown()
            esperar(liberar)
        }

        viewModel.sendMessage("primero")
        assertTrue(enPublicacion.await(3, TimeUnit.SECONDS))

        // STOP arranca: la comprobación de "solicitud en vuelo" queda
        // fija (la tarea está publicando) y su invalidación se encola
        // detrás del monitor de la publicación.
        val enInFlight = CountDownLatch(1)
        val liberarStop = CountDownLatch(1)
        viewModel.testHookAfterInFlightCheck = {
            enInFlight.countDown()
            esperar(liberarStop)
        }
        val stop = Thread({ viewModel.stopActions() }, "capri-stop").apply {
            isDaemon = true
            start()
        }
        assertTrue(enInFlight.await(3, TimeUnit.SECONDS))

        // La publicación termina PRIMERO (registro + estado en la
        // misma sección); después se libera STOP y su invalidación
        // queda ordenada después de lo publicado.
        liberar.countDown()
        unir(hilos)
        liberarStop.countDown()
        stop.join(5_000)
        assertFalse("STOP sin terminar", stop.isAlive)

        // La publicación GANÓ: el registro en el contexto y la
        // publicación se completaron (en la misma sección) antes de la
        // invalidación de STOP. La respuesta forma parte de la
        // conversación.
        assertTrue(
            viewModel.core.getContext().any { it.content == "respuesta comprometida" }
        )
        assertTrue(viewModel.messages.any { it.text == "respuesta comprometida" })
        assertTrue(viewModel.status.value.contains("cancelada"))

        // El historial siguiente incluye la respuesta PUBLICADA, y
        // solo contiene respuestas efectivamente publicadas.
        viewModel.testHookDuringPublish = null
        viewModel.testHookAfterInFlightCheck = null
        viewModel.sendMessage("segundo")
        unir(hilos)

        assertEquals("respuesta nueva", viewModel.messages.last().text)
        assertEquals("una petición por turno", 2, fake.requests.size)

        val historial = fake.requests[1].history
        assertEquals(
            listOf("primero", "respuesta comprometida"),
            historial.map { it.text }
        )
        val publicados = viewModel.messages
            .filter { it.author == ChatAuthor.CAPRI }
            .map { it.text }
        val enHistorial = historial.filter { it.author == AiTurnAuthor.CAPRI }
        assertTrue(
            "el historial solo puede contener respuestas publicadas: $historial",
            enHistorial.all { it.text in publicados }
        )
    }

    /**
     * A″ — el commit gana pero STOP llega ANTES de la publicación: el
     * registro pendiente se DESCARTA y jamás entra en el contexto ni
     * en el historial siguiente (era el huérfano que reproducía la
     * revisión de T7b).
     */
    @Test
    fun siStopGanaAntesDePublicarElRegistroPendienteSeDescarta() {
        val fake = ClienteFijo(
            AiResult.Success("respuesta comprometida"),
            AiResult.Success("respuesta nueva")
        )
        val hilos = mutableListOf<Thread>()
        val viewModel = vmAutorizado(fake, ejecutorCapturando(hilos))

        // Pausa ENTRE el commit (turno aún vigente: registro pendiente
        // creado) y la publicación.
        val antesDePublicar = CountDownLatch(1)
        val liberar = CountDownLatch(1)
        viewModel.testHookAfterGenerate = {
            antesDePublicar.countDown()
            esperar(liberar)
        }

        viewModel.sendMessage("primero")
        assertTrue(antesDePublicar.await(3, TimeUnit.SECONDS))

        // STOP se completa ANTES de intentar publicar: la invalidación
        // gana y el registro pendiente se descarta.
        viewModel.stopActions()
        liberar.countDown()
        unir(hilos)

        assertTrue(
            viewModel.core.getContext().none { it.content == "respuesta comprometida" }
        )
        assertEquals(2, viewModel.messages.size)
        assertTrue(viewModel.messages.none { it.text == "respuesta comprometida" })

        // Y el historial de la petición siguiente no contiene huérfanos.
        viewModel.testHookAfterGenerate = null
        viewModel.sendMessage("segundo")
        unir(hilos)

        assertEquals("respuesta nueva", viewModel.messages.last().text)
        assertEquals("una petición por turno", 2, fake.requests.size)
        assertEquals(
            listOf("primero"),
            fake.requests[1].history.map { it.text }
        )
    }

    // ---------------------------------------------------------------
    // Utilidades
    // ---------------------------------------------------------------

    private fun vmAutorizado(
        fake: CapriAiClient,
        ejecutor: Executor
    ): CapriChatViewModel {
        val viewModel = CapriChatViewModel(aiClientOverride = fake, executor = ejecutor)
        viewModel.grantExternalConsent()
        return viewModel
    }

    /** Ejecutor que lanza cada tarea en un hilo propio y los registra. */
    private fun ejecutorCapturando(hilos: MutableList<Thread>): Executor =
        Executor { runnable ->
            val hilo = Thread(runnable, "capri-reply").apply {
                isDaemon = true
                start()
            }
            synchronized(hilos) { hilos.add(hilo) }
        }

    /** Espera la terminación real de todas las tareas (sin sleeps). */
    private fun unir(hilos: MutableList<Thread>) {
        val copia = synchronized(hilos) { hilos.toList() }
        for (hilo in copia) {
            hilo.join(5_000)
            assertFalse("tarea sin terminar", hilo.isAlive)
        }
        synchronized(hilos) { hilos.clear() }
    }

    /**
     * Cliente con resultado TARDÍO: su primera llamada espera la
     * señal (gate) y devuelve `resultadoTardio` INCLUSO si la
     * interrupción de la cancelación llega mientras espera (la
     * protección contra resultados antiguos debe estar en la capa de
     * orquestación). La segunda llamada responde inmediatamente.
     */
    private class ClienteTardio(
        private val gate: CountDownLatch,
        private val resultadoTardio: AiResult,
        private val resultadoNuevo: AiResult
    ) : CapriAiClient {
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val requests = mutableListOf<AiRequest>()

        override fun ask(request: AiRequest): AiResult {
            requests.add(request)
            if (requests.size == 1) {
                started.countDown()
                try {
                    gate.await()
                } catch (_: InterruptedException) {
                    // Devuelve el resultado pese a la interrupción:
                    // simula una solicitud que completa tras cancelar.
                }
                finished.countDown()
                return resultadoTardio
            }
            return resultadoNuevo
        }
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

    /**
     * Cliente que responde con resultados guionizados por llamada
     * (repite el último cuando se agota la guion).
     */
    private class ClienteFijo(
        vararg resultados: AiResult
    ) : CapriAiClient {
        val requests = mutableListOf<AiRequest>()
        private val guion = resultados.toList()

        override fun ask(request: AiRequest): AiResult {
            requests.add(request)
            val indice = (requests.size - 1).coerceAtMost(guion.size - 1)
            return guion[indice]
        }
    }

    /** Cliente que lanza la excepción dada en su única llamada. */
    private class ClienteQueLanza(
        private val error: Throwable
    ) : CapriAiClient {
        override fun ask(request: AiRequest): AiResult = throw error
    }

    /** Cliente que lanza en la primera llamada y responde en la segunda. */
    private class ClienteQueLanzaPorTurno(
        private val primero: Throwable,
        private val segundo: AiResult
    ) : CapriAiClient {
        val requests = mutableListOf<AiRequest>()
        private var llamada = 0

        override fun ask(request: AiRequest): AiResult {
            requests.add(request)
            llamada += 1
            if (llamada == 1) throw primero
            return segundo
        }
    }
}
