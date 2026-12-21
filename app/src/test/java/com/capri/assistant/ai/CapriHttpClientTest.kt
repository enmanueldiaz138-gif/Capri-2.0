package com.capri.assistant.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.PrintStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Pruebas del cliente HTTP Android (Etapa 3).
 *
 * Un servidor HTTP mínimo sobre [ServerSocket] (sin dependencias
 * nuevas) cubre los 13 escenarios obligatorios: 200 válido,
 * respuesta vacía, JSON inválido, respuesta > 4000 caracteres,
 * HTTP 400/401/429/502/504, error de conexión, timeout,
 * cancelación y ausencia de secretos en logs.
 */
class CapriHttpClientTest {

    private val workers = mutableListOf<FakeWorker>()

    @After
    fun tearDown() {
        workers.forEach { it.close() }
        workers.clear()
    }

    // ---------------------------------------------------------------
    // 1. Respuesta HTTP 200 válida (y esquema de la petición)
    // ---------------------------------------------------------------

    @Test
    fun respuesta200ValidaDevuelveSuccess() {
        val worker = worker(
            body = "{\"reply\":\"Hola desde Grok\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val client = client(worker, FakeIntegrity("token-de-prueba"))

        val result = client.ask(
            AiRequest(
                message = "hola",
                history = listOf(
                    AiTurn(AiTurnAuthor.USER, "previo"),
                    AiTurn(AiTurnAuthor.CAPRI, "respuesta previa")
                ),
                context = "IDENTIDAD: Capri"
            )
        )

        assertTrue(result is AiResult.Success)
        assertEquals("Hola desde Grok", (result as AiResult.Success).text)

        // Esquema de petición POST JSON exacto.
        assertEquals("POST", worker.capturedMethod)
        assertTrue(worker.capturedHeaders["content-type"]!!.startsWith("application/json"))
        assertEquals(
            "token-de-prueba",
            worker.capturedHeaders["x-capri-integrity-token"]
        )
        assertEquals(
            "{\"message\":\"hola\",\"history\":" +
                "[{\"author\":\"USER\",\"text\":\"previo\"}," +
                "{\"author\":\"CAPRI\",\"text\":\"respuesta previa\"}]," +
                "\"context\":\"IDENTIDAD: Capri\"}",
            worker.capturedBody
        )
    }

    @Test
    fun elTextoConComillasYSaltosDeLineaSeEscapaCorrectamente() {
        val worker = worker(
            body = "{\"reply\":\"ok\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val client = client(worker)

        client.ask(AiRequest(message = "Hola \"Capri\"\n\t\\ñ😀"))

        assertEquals(
            "{\"message\":\"Hola \\\"Capri\\\"\\n\\t\\\\ñ😀\",\"history\":[],\"context\":\"\"}",
            worker.capturedBody
        )
    }

    // ---------------------------------------------------------------
    // 2. Respuesta vacía
    // ---------------------------------------------------------------

    @Test
    fun respuestaVaciaDevuelveInvalidResponse() {
        val worker = worker(body = "")
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    // ---------------------------------------------------------------
    // 3. JSON inválido
    // ---------------------------------------------------------------

    @Test
    fun jsonInvalidoDevuelveInvalidResponse() {
        val worker = worker(body = "<html>oops</html>")
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    @Test
    fun jsonValidoFueraDeContratoDevuelveInvalidResponse() {
        // Falta `origin` y `reply` no es cadena: fuera de contrato.
        val worker = worker(body = "{\"reply\":42}")
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    // ---------------------------------------------------------------
    // 4. Respuesta superior a 4000 caracteres
    // ---------------------------------------------------------------

    @Test
    fun respuestaMayorQueMaxReplyLengthDevuelveInvalidResponse() {
        val worker = worker(
            body = "{\"reply\":\"" + "a".repeat(MAX_REPLY_LENGTH + 1) +
                "\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    @Test
    fun respuestaDeExactamenteMaxReplyLengthEsValida() {
        val texto = "a".repeat(MAX_REPLY_LENGTH)
        val worker = worker(
            body = "{\"reply\":\"$texto\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.Success)
        assertEquals(MAX_REPLY_LENGTH, (result as AiResult.Success).text.length)
    }

    @Test
    fun cuerpoGiganteDevuelveInvalidResponse() {
        val worker = worker(
            body = "{\"reply\":\"" + "a".repeat(70_000) +
                "\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    // ---------------------------------------------------------------
    // 5-9. Errores HTTP → AiResult.HttpError(código)
    // ---------------------------------------------------------------

    @Test
    fun http400DevuelveHttpError() = assertHttpError(400)

    @Test
    fun http401DevuelveHttpError() = assertHttpError(401)

    @Test
    fun http429DevuelveHttpError() = assertHttpError(429)

    @Test
    fun http502DevuelveHttpError() = assertHttpError(502)

    @Test
    fun http504DevuelveHttpError() = assertHttpError(504)

    private fun assertHttpError(code: Int) {
        val worker = worker(status = code, body = "{\"error\":\"no importa\"}")
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue("Esperaba HttpError($code), llegó: $result", result is AiResult.HttpError)
        assertEquals(code, (result as AiResult.HttpError).code)
    }

    // ---------------------------------------------------------------
    // 10. Error de conexión
    // ---------------------------------------------------------------

    @Test
    fun errorDeConexionDevuelveNetworkError() {
        val puertoLibre = ServerSocket(0).use { it.localPort }
        val client = CapriHttpClient("http://127.0.0.1:$puertoLibre")
        val result = client.ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.NetworkError)
    }

    // ---------------------------------------------------------------
    // 11. Timeout
    // ---------------------------------------------------------------

    @Test
    fun timeoutDevuelveTimeout() {
        val worker = worker(delayMs = 3_000)
        val client = client(worker, readTimeoutMs = 150)
        val result = client.ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.Timeout)
    }

    // ---------------------------------------------------------------
    // 12. Cancelación de solicitud
    // ---------------------------------------------------------------

    @Test
    fun cancelacionInterrumpeLaSolicitud() {
        val worker = worker(hang = true)
        // readTimeout corto como red de seguridad: aunque el
        // disconnect() del JDK no desbloquee la lectura en el
        // acto, la solicitud termina pronto y, como la llamada
        // quedó marcada como cancelada, se reporta igualmente
        // como CancellationException.
        val client = client(worker, readTimeoutMs = 4_000)
        val resultado = AtomicReference<Any?>()

        val hilo = Thread {
            try {
                resultado.set(client.ask(AiRequest(message = "hola")))
            } catch (error: Throwable) {
                resultado.set(error)
            }
        }
        hilo.start()

        assertTrue(worker.requestReceived.await(3, TimeUnit.SECONDS))
        client.cancelPending()
        hilo.join(10_000)

        assertFalse("La solicitud cancelada debía terminar", hilo.isAlive)
        val value = resultado.get()
        assertTrue(
            "Esperaba CancellationException, llegó: $value",
            value is CancellationException
        )
    }

    @Test
    fun elClienteSigueUtilizableTrasUnaCancelacion() {
        val worker = worker(
            body = "{\"reply\":\"ok\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val client = client(worker)
        assertTrue(client.ask(AiRequest(message = "uno")) is AiResult.Success)
        client.cancelPending() // sin llamadas en vuelo: no-op
        assertTrue(client.ask(AiRequest(message = "dos")) is AiResult.Success)
        assertEquals(2, worker.accepted)
    }

    // ---------------------------------------------------------------
    // 13. Ausencia de exposición de secretos en logs
    // ---------------------------------------------------------------

    @Test
    fun noSeExponeNadaEnLogs() {
        val secretos = listOf(
            "MENSAJE-SECRETO-DEL-USUARIO",
            "CONTEXTO-SECRETO-DEL-USUARIO",
            "TOKEN-SECRETO-DEL-APK",
            "SECRETO-QUE-NO-DEBE-VIAJAR"
        )
        val capturedOut = ByteArrayOutputStream()
        val capturedErr = ByteArrayOutputStream()
        val outReal = System.out
        val errReal = System.err
        try {
            System.setOut(PrintStream(capturedOut))
            System.setErr(PrintStream(capturedErr))

            val ok = worker(
                body = "{\"reply\":\"respuesta\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
            )
            val conToken = CapriHttpClient(
                "http://127.0.0.1:${ok.port}",
                integrity = FakeIntegrity("TOKEN-SECRETO-DEL-APK")
            )
            conToken.ask(
                AiRequest(
                    message = "MENSAJE-SECRETO-DEL-USUARIO",
                    context = "CONTEXTO-SECRETO-DEL-USUARIO"
                )
            )

            val fallo = worker(status = 500, body = "SECRETO-QUE-NO-DEBE-VIAJAR")
            val sinToken = CapriHttpClient(
                "http://127.0.0.1:${fallo.port}",
                integrity = FakeIntegrity()
            )
            sinToken.ask(AiRequest(message = "MENSAJE-SECRETO-DEL-USUARIO"))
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
    // Honestidad de origen: el fallback del Worker nunca es Success
    // ---------------------------------------------------------------

    @Test
    fun origenFallbackDelWorkerNuncaEsExito() {
        val worker = worker(
            body = "{\"reply\":\"texto del fallback\",\"model\":\"local-fallback\",\"origin\":\"fallback\"}"
        )
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    @Test
    fun origenDesconocidoNuncaEsExito() {
        val worker = worker(
            body = "{\"reply\":\"texto\",\"model\":\"x\",\"origin\":\"grok-falso\"}"
        )
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    @Test
    fun respuestaFallbackConModelValidoSigueSinSerExitoExterno() {
        // Contrato COMPLETO y válido (incluido model no vacío), pero
        // origin ≠ grok: jamás se acepta como éxito del motor
        // externo (honestidad de origen intacta tras la validación
        // estricta de model).
        val worker = worker(
            body = """{"reply":"texto del fallback","model":"grok-4","origin":"fallback"}"""
        )
        val result = client(worker).ask(AiRequest(message = "hola"))
        assertTrue(result is AiResult.InvalidResponse)
    }

    // ---------------------------------------------------------------
    // Contrato de historial (Etapa 1): tope y truncado
    // ---------------------------------------------------------------

    @Test
    fun historialSeTruncaYSeLimitaSegunElContrato() {
        val worker = worker(
            body = "{\"reply\":\"ok\",\"model\":\"grok-4\",\"origin\":\"grok\"}"
        )
        val client = client(worker)

        val turnos = (0 until MAX_HISTORY_TURNS + 2).map { indice ->
            val author = if (indice % 2 == 0) AiTurnAuthor.USER else AiTurnAuthor.CAPRI
            AiTurn(author, "turno-$indice")
        } + AiTurn(AiTurnAuthor.USER, "x".repeat(MAX_TURN_LENGTH + 500))

        client.ask(AiRequest(message = "hola", history = turnos))

        // Se envían exactamente MAX_HISTORY_TURNS turnos: los más
        // recientes (se descartan los tres primeros de 13).
        assertEquals(MAX_HISTORY_TURNS, worker.capturedBody.split("\"author\"").size - 1)
        assertFalse(worker.capturedBody.contains("\"text\":\"turno-0\""))
        assertFalse(worker.capturedBody.contains("\"text\":\"turno-1\""))
        assertFalse(worker.capturedBody.contains("\"text\":\"turno-2\""))
        assertTrue(worker.capturedBody.contains("\"text\":\"turno-3\""))
        assertTrue(worker.capturedBody.contains("\"text\":\"turno-11\""))
        // El último turno se trunca a MAX_TURN_LENGTH caracteres.
        val contenidoUltimo = worker.capturedBody
            .substringAfterLast("\"text\":\"")
            .substringBefore("\"}")
        assertEquals(MAX_TURN_LENGTH, contenidoUltimo.length)
    }

    // ---------------------------------------------------------------
    // Seguridad de transporte y configuración
    // ---------------------------------------------------------------

    @Test
    fun endpointHttpRemotoEsRechazado() {
        try {
            CapriHttpClient("http://ejemplo.com/chat")
            throw AssertionError("Debía rechazar HTTP remoto")
        } catch (esperada: IllegalArgumentException) {
            assertNotNull(esperada.message)
        }
    }

    @Test
    fun endpointConCredencialesEsRechazado() {
        try {
            CapriHttpClient("https://user:pass@worker.example.invalid")
            throw AssertionError("Debía rechazar credenciales en la URL")
        } catch (esperada: IllegalArgumentException) {
            assertNotNull(esperada.message)
        }
    }

    @Test
    fun endpointHttpsPlaceholderEsValido() {
        val client = CapriHttpClient(CapriHttpClient.PLACEHOLDER_ENDPOINT)
        assertNotNull(client)
    }

    // ---------------------------------------------------------------
    // Play Integrity (Etapa 9.7): cabecera, hash exacto y fail-closed
    // ---------------------------------------------------------------

    @Test
    fun elTokenDeIntegridadViajaEnLaCabeceraCorrecta() {
        val worker = worker(body = "{\"reply\":\"ok\",\"model\":\"m\",\"origin\":\"grok\"}")
        val fake = FakeIntegrity("token-de-prueba")
        client(worker, fake).ask(AiRequest(message = "hola"))

        // Criterio Android 2: la cabecera correcta, y solo esa.
        assertEquals(
            "token-de-prueba",
            worker.capturedHeaders["x-capri-integrity-token"]
        )
        assertFalse(worker.capturedHeaders.containsKey("x-capri-token"))
    }

    @Test
    fun elHashPedidoAlProveedorEsElDelCuerpoExactoTransmitido() {
        val worker = worker(body = "{\"reply\":\"ok\",\"model\":\"m\",\"origin\":\"grok\"}")
        val fake = FakeIntegrity()
        client(worker, fake).ask(
            AiRequest(message = "hola", context = "IDENTIDAD: Capri")
        )

        // Criterio Android 1 (nivel HTTP): el hash que el cliente
        // compromete es reproducible del cuerpo EXACTO que llegó.
        assertEquals(1, fake.requests)
        val hashEsperado = CapriIntegrity.requestHashOf(worker.capturedBody)
        assertEquals(hashEsperado, fake.lastRequestHash)
    }

    @Test
    fun sinTokenDeIntegridadNoSeTransmiteLaSolicitud() {
        // Criterio Android 3: si el proveedor de integridad falla,
        // la solicitud NO se transmite y el resultado es NetworkError.
        val worker = worker(body = "{\"reply\":\"ok\",\"model\":\"m\",\"origin\":\"grok\"}")
        val cliente = client(worker, FakeIntegrity(token = null))

        val resultado = cliente.ask(AiRequest(message = "hola"))
        assertTrue(resultado is AiResult.NetworkError)
        assertEquals(0, worker.accepted)

        // Sin fuente de integridad, tampoco se transmite nada.
        val sinFuente = CapriHttpClient("http://127.0.0.1:${worker.port}")
        assertTrue(sinFuente.ask(AiRequest(message = "hola")) is AiResult.NetworkError)
        assertEquals(0, worker.accepted)
    }

    @Test
    fun askEnHiloPrincipalEsRechazado() {
        val worker = worker(body = "{\"reply\":\"ok\",\"model\":\"m\",\"origin\":\"grok\"}")
        val client = client(worker)
        val resultado = AtomicReference<Any?>()

        val hiloPrincipal = Thread({
            try {
                resultado.set(client.ask(AiRequest(message = "hola")))
            } catch (error: Throwable) {
                resultado.set(error)
            }
        }, "main")
        hiloPrincipal.start()
        hiloPrincipal.join(3_000)

        val value = resultado.get()
        assertTrue(
            "Esperaba IllegalStateException en el hilo principal, llegó: $value",
            value is IllegalStateException
        )
    }

    // ---------------------------------------------------------------
    // Utilidades
    // ---------------------------------------------------------------

    private fun worker(
        status: Int = 200,
        body: String = "",
        delayMs: Long = 0,
        hang: Boolean = false
    ): FakeWorker {
        val worker = FakeWorker(status, body, delayMs, hang)
        workers.add(worker)
        worker.start()
        return worker
    }

    private fun client(
        worker: FakeWorker,
        integrity: CapriIntegrityTokenSource = FakeIntegrity(),
        readTimeoutMs: Int = 5_000
    ) = CapriHttpClient(
        "http://127.0.0.1:${worker.port}",
        integrity = integrity,
        readTimeoutMs = readTimeoutMs
    )

    /**
     * Servidor HTTP/1.1 mínimo para pruebas: registra la petición
     * y responde con la guionización indicada.
     */
    private class FakeWorker(
        private val status: Int,
        private val body: String,
        private val delayMs: Long,
        private val hang: Boolean
    ) : Closeable {

        private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        private val hangLatch = CountDownLatch(1)

        val port: Int get() = server.localPort
        val requestReceived = CountDownLatch(1)

        @Volatile var capturedMethod: String = ""
        @Volatile var capturedHeaders: Map<String, String> = emptyMap()
        @Volatile var capturedBody: String = ""
        @Volatile var accepted: Int = 0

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
            val partes = lineas[0].split(" ")
            capturedMethod = partes.getOrElse(0) { "" }
            capturedHeaders = lineas.drop(1)
                .filter { it.contains(":") }
                .associate {
                    val (clave, valor) = it.split(":", limit = 2)
                    clave.trim().lowercase() to valor.trim()
                }
            val length = capturedHeaders["content-length"]?.toIntOrNull() ?: 0
            val buffer = ByteArray(length)
            var leidos = 0
            while (leidos < length) {
                val n = input.read(buffer, leidos, length - leidos)
                if (n < 0) break
                leidos += n
            }
            capturedBody = String(buffer, 0, leidos, Charsets.UTF_8)
            requestReceived.countDown()

            if (hang) {
                hangLatch.await()
                return
            }
            if (delayMs > 0) Thread.sleep(delayMs)

            val cuerpo = body.toByteArray(Charsets.UTF_8)
            val respuesta = StringBuilder()
            respuesta.append("HTTP/1.1 ").append(status).append(" X\r\n")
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
            hangLatch.countDown()
            runCatching { server.close() }
        }
    }
}
