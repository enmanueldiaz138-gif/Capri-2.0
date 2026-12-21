package com.capri.assistant.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pruebas avanzadas de RESPUESTAS HTTP del cliente [CapriHttpClient]
 * (hallazgos H1 y H4 de la auditoría de endurecimiento):
 *
 * H1 — respuestas fragmentadas y límites de tamaño:
 *  - superar [MAX_RESPONSE_BYTES] DURANTE la lectura por fragmentos
 *    (la ruta de acumulación, no la de Content-Length declarado),
 *  - respuestas sin Content-Length conocido (chunked),
 *  - transmisión en muchos fragmentos,
 *  - cuerpo exactamente en el límite y un byte por encima,
 *  - acumulación acotada (el cliente corta sin leerlo todo),
 *  - cierre correcto de la conexión en cada caso.
 *
 * H4 — respuestas inesperadas: 204 sin contenido, JSON válido con
 * estructura incorrecta, campos obligatorios ausentes, tipos
 * inesperados, `model` vacío/en blanco, errores durante la lectura
 * del cuerpo y respuestas HTTP no exitosas (302 sin seguimiento).
 *
 * Invariante comprobado en todos los casos: NINGUNA respuesta inválida
 * se convierte jamás en [AiResult.Success].
 *
 * Servidor HTTP local propio sobre [ServerSocket], sin servicios
 * externos y sin `Thread.sleep` (esperas bloqueantes acotadas por
 * `SO_TIMEOUT`).
 */
class CapriHttpResponseEdgeTest {

    /**
     * Tope de bytes del cuerpo de respuesta del contrato. El valor
     * productivo vive en `CapriHttpClient` (privado); se fija aquí
     * explícitamente para probar las fronteras exactas.
     */
    private val maxResponseBytes: Int = 64 * 1024

    private val servers = mutableListOf<RawHttpServer>()

    @After
    fun tearDown() {
        for (server in servers) {
            server.close()
        }
        servers.clear()
    }

    // ---------------------------------------------------------------
    // H1 — respuestas fragmentadas y límites
    // ---------------------------------------------------------------

    @Test
    fun cuerpoQueSuperaElLimiteDuranteLaLecturaPorFragmentosEsInvalidResponse() {
        // 256 KB transmitidos en fragmentos de 8 KB, SIN Content-Length
        // (chunked): el límite solo puede frenarse durante la lectura.
        val server = rawServer { out ->
            writeChunkedHead(out, status = 200)
            val fragmento = ByteArray(8 * 1024) { 'x'.code.toByte() }
            repeat(32) {
                writeChunk(out, fragmento)
            }
            writeChunkEnd(out)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "El cuerpo excesivo durante la lectura debe ser InvalidResponse: $result",
            result is AiResult.InvalidResponse
        )
        assertTrue(
            "El cliente debía cerrar la conexión sin consumir todo el cuerpo",
            server.awaitClientClose()
        )
    }

    @Test
    fun respuestaSinContentLengthValidaEsSuccess() {
        val body = "{\"reply\":\"hola fragmentada\",\"model\":\"m\",\"origin\":\"grok\"}"
        val server = rawServer { out ->
            writeChunkedHead(out, status = 200)
            writeChunk(out, body.toByteArray(Charsets.UTF_8))
            writeChunkEnd(out)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue("Esperaba Success: $result", result is AiResult.Success)
        assertEquals("hola fragmentada", (result as AiResult.Success).text)
        assertTrue(server.awaitClientClose())
    }

    @Test
    fun respuestaTransmitidaEnMuchosFragmentosEsSuccess() {
        val body = "{\"reply\":\"muy fragmentada\",\"model\":\"m\",\"origin\":\"grok\"}"
        val server = rawServer { out ->
            writeChunkedHead(out, status = 200)
            // Un fragmento por cada pocos bytes: el cliente debe
            // reconstruir el cuerpo completo sin depender del tamaño.
            for (piece in body.toByteArray(Charsets.UTF_8).toList().chunked(3)) {
                writeChunk(out, piece.toByteArray())
            }
            writeChunkEnd(out)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue("Esperaba Success: $result", result is AiResult.Success)
        assertEquals("muy fragmentada", (result as AiResult.Success).text)
    }

    @Test
    fun cuerpoDeExactamenteElLimiteDeBytesEsAceptado() {
        // Cuerpo de EXACTAMENTE MAX_RESPONSE_BYTES (65536) bytes,
        // chunked, con un reply válido dentro del límite de texto.
        val body = cuerpoDeTamanoExacto(maxResponseBytes)
        assertEquals(maxResponseBytes, body.toByteArray(Charsets.UTF_8).size)

        val server = rawServer { out ->
            writeChunkedHead(out, status = 200)
            val bytes = body.toByteArray(Charsets.UTF_8)
            for (piece in bytes.toList().chunked(4096)) {
                writeChunk(out, piece.toByteArray())
            }
            writeChunkEnd(out)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un cuerpo exactamente en el límite debe aceptarse: $result",
            result is AiResult.Success
        )
    }

    @Test
    fun cuerpoUnBytePorEncimaDelLimiteEsInvalidResponse() {
        val body = cuerpoDeTamanoExacto(maxResponseBytes + 1)
        assertEquals(maxResponseBytes + 1, body.toByteArray(Charsets.UTF_8).size)

        val server = rawServer { out ->
            writeChunkedHead(out, status = 200)
            val bytes = body.toByteArray(Charsets.UTF_8)
            for (piece in bytes.toList().chunked(4096)) {
                writeChunk(out, piece.toByteArray())
            }
            writeChunkEnd(out)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un solo byte por encima del límite debe ser InvalidResponse: $result",
            result is AiResult.InvalidResponse
        )
        assertTrue(server.awaitClientClose())
    }

    @Test
    fun cuerpoGiganteEnStreamNoSeAcumulaEnteramenteEnMemoria() {
        // 2 MB en fragmentos: el cliente debe abortar al cruzar el
        // límite (acumulación acotada) y cerrar la conexión sin
        // esperar a que el servidor termine de enviar.
        val server = rawServer { out ->
            writeChunkedHead(out, status = 200)
            val fragmento = ByteArray(8 * 1024) { 'y'.code.toByte() }
            repeat(256) {
                writeChunk(out, fragmento)
            }
            writeChunkEnd(out)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "El stream gigante debe terminar en InvalidResponse: $result",
            result is AiResult.InvalidResponse
        )
        assertTrue(
            "El cliente debía desconectarse sin recibir los 2 MB completos",
            server.awaitClientClose()
        )
    }

    @Test
    fun laConexionSeCierraTrasUnaRespuestaValida() {
        val server = rawServer { out ->
            val body = "{\"reply\":\"ok\",\"model\":\"m\",\"origin\":\"grok\"}"
                .toByteArray(Charsets.UTF_8)
            writeHead(out, status = 200, extraHeaders = listOf("Content-Length: ${body.size}"))
            out.write(body)
            out.flush()
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(result is AiResult.Success)
        assertTrue(
            "Toda respuesta (incluso válida) debe terminar con la conexión cerrada",
            server.awaitClientClose()
        )
    }

    // ---------------------------------------------------------------
    // H4 — respuestas inesperadas (ninguna se convierte en Success)
    // ---------------------------------------------------------------

    @Test
    fun http204SinContenidoEsInvalidResponse() {
        val server = rawServer { out ->
            writeHead(out, status = 204)
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un 204 sin contenido nunca es Success: $result",
            result is AiResult.InvalidResponse
        )
    }

    @Test
    fun jsonValidoConEstructuraIncorrectaNuncaEsSuccess() {
        val estructurasIncorrectas = listOf(
            "[]",
            "\"hola\"",
            "42",
            "true",
            "{\"respuesta\":\"x\",\"modelo\":\"m\"}"
        )
        for (body in estructurasIncorrectas) {
            val server = rawServer { out ->
                val bytes = body.toByteArray(Charsets.UTF_8)
                writeHead(out, status = 200, extraHeaders = listOf("Content-Length: ${bytes.size}"))
                out.write(bytes)
                out.flush()
            }
            val result = client(server).ask(AiRequest(message = "hola"))
            assertTrue(
                "JSON válido pero fuera de contrato ($body) no debe ser Success: $result",
                result is AiResult.InvalidResponse
            )
        }
    }

    @Test
    fun camposObligatoriosAusentesNuncaSonSuccess() {
        val incompletas = listOf(
            "{\"model\":\"m\",\"origin\":\"grok\"}",          // sin reply
            "{\"reply\":\"x\",\"model\":\"m\"}",              // sin origin
            "{\"reply\":\"x\",\"origin\":\"grok\"}"           // sin model
        )
        for (body in incompletas) {
            val server = rawServer { out ->
                val bytes = body.toByteArray(Charsets.UTF_8)
                writeHead(out, status = 200, extraHeaders = listOf("Content-Length: ${bytes.size}"))
                out.write(bytes)
                out.flush()
            }
            val result = client(server).ask(AiRequest(message = "hola"))
            assertTrue(
                "Respuesta incompleta ($body) no debe ser Success: $result",
                result is AiResult.InvalidResponse
            )
        }
    }

    @Test
    fun tiposInesperadosNuncaSonSuccess() {
        val conTiposRaros = listOf(
            "{\"reply\":[1,2],\"model\":\"m\",\"origin\":\"grok\"}",
            "{\"reply\":\"x\",\"model\":\"m\",\"origin\":7}",
            "{\"reply\":true,\"model\":false,\"origin\":\"grok\"}"
        )
        for (body in conTiposRaros) {
            val server = rawServer { out ->
                val bytes = body.toByteArray(Charsets.UTF_8)
                writeHead(out, status = 200, extraHeaders = listOf("Content-Length: ${bytes.size}"))
                out.write(bytes)
                out.flush()
            }
            val result = client(server).ask(AiRequest(message = "hola"))
            assertTrue(
                "Tipos inesperados ($body) no deben ser Success: $result",
                result is AiResult.InvalidResponse
            )
        }
    }

    @Test
    fun modelVacioOEnBlancoNuncaEsSuccess() {
        val modelsInvalidos = listOf(
            "{\"reply\":\"x\",\"model\":\"\",\"origin\":\"grok\"}",
            "{\"reply\":\"x\",\"model\":\"   \",\"origin\":\"grok\"}"
        )
        for (body in modelsInvalidos) {
            val server = rawServer { out ->
                val bytes = body.toByteArray(Charsets.UTF_8)
                writeHead(out, status = 200, extraHeaders = listOf("Content-Length: ${bytes.size}"))
                out.write(bytes)
                out.flush()
            }
            val result = client(server).ask(AiRequest(message = "hola"))
            assertTrue(
                "model vacío o en blanco ($body) no debe ser Success: $result",
                result is AiResult.InvalidResponse
            )
        }
    }

    @Test
    fun cuerpoTruncadoSegunContentLengthNuncaEsSuccess() {
        // Content-Length promete 100 bytes y solo llegan 20: el fallo
        // ocurre DURANTE la lectura del cuerpo. Nunca puede ser
        // Success (observado: InvalidResponse por cuerpo incompleto).
        val server = rawServer(verificarCierre = false) { out ->
            writeHead(out, status = 200, extraHeaders = listOf("Content-Length: 100"))
            out.write("{\"reply\":\"parc".toByteArray(Charsets.UTF_8))
            out.flush()
            // Cierre prematuro: el servidor termina aquí.
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un cuerpo truncado nunca es Success ni respuesta válida: $result",
            result is AiResult.InvalidResponse
        )
    }

    @Test
    fun cuerpoCompletoPeroMasCortoQueSuContentLengthNuncaEsSuccess() {
        // REGRESIÓN del defecto hallado en esta subetapa: un JSON
        // completo y válido, pero MÁS CORTO que el Content-Length
        // declarado, es una respuesta incompleta (framing HTTP
        // violado) y jamás debe aceptarse como éxito.
        val body = "{\"reply\":\"x\",\"model\":\"m\",\"origin\":\"grok\"}"
        assertTrue(body.toByteArray(Charsets.UTF_8).size < 100)

        val server = rawServer(verificarCierre = false) { out ->
            writeHead(out, status = 200, extraHeaders = listOf("Content-Length: 100"))
            out.write(body.toByteArray(Charsets.UTF_8))
            out.flush()
            // Cierre prematuro: faltan bytes respecto de lo declarado.
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un cuerpo más corto que su Content-Length jamás es " +
                "Success (respuesta incompleta): $result",
            result !is AiResult.Success
        )
    }

    @Test
    fun cuerpoChunkedCortadoAMitadEsNetworkError() {
        // Un chunk promete más datos de los que llegan y la conexión
        // se corta a mitad de la lectura.
        val server = rawServer(verificarCierre = false) { out ->
            writeChunkedHead(out, status = 200)
            // Chunk de 32 bytes del que solo se escriben 10.
            out.write("20\r\n".toByteArray(Charsets.ISO_8859_1))
            out.write("{\"reply\":\"12345".toByteArray(Charsets.UTF_8))
            out.flush()
            // Sin \r\n final ni chunk de cierre: cierre prematuro.
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un chunk cortado a mitad nunca es Success: $result",
            result is AiResult.NetworkError
        )
    }

    @Test
    fun http302NoSeSigueYDevuelveHttpError() {
        val server = rawServer { out ->
            writeHead(
                out,
                status = 302,
                extraHeaders = listOf(
                    "Location: https://otro-sitio.example.invalid/",
                    "Content-Length: 0"
                )
            )
        }

        val result = client(server).ask(AiRequest(message = "hola"))

        assertTrue(
            "Un 302 no debe seguirse ni convertirse en Success: $result",
            result is AiResult.HttpError
        )
        assertEquals(302, (result as AiResult.HttpError).code)
    }

    // ---------------------------------------------------------------
    // Utilidades
    // ---------------------------------------------------------------

    /**
     * Cuerpo JSON válido de EXACTAMENTE `bytes` bytes (UTF-8) con un
     * `reply` de 4000 caracteres y un relleno ignorado por el parser.
     */
    private fun cuerpoDeTamanoExacto(bytes: Int): String {
        val reply = "a".repeat(MAX_REPLY_LENGTH)
        val base = "{\"reply\":\"$reply\",\"model\":\"m\",\"origin\":\"grok\",\"pad\":\"\"}"
        val pad = bytes - base.length
        require(pad >= 0) { "El cuerpo base ya supera $bytes bytes" }
        return "{\"reply\":\"$reply\",\"model\":\"m\",\"origin\":\"grok\",\"pad\":\"" +
            "x".repeat(pad) + "\"}"
    }

    private fun rawServer(
        verificarCierre: Boolean = true,
        responder: (OutputStream) -> Unit
    ): RawHttpServer {
        val server = RawHttpServer(verificarCierre, responder)
        servers.add(server)
        server.start()
        return server
    }

    private fun client(server: RawHttpServer) =
        CapriHttpClient(
            "http://127.0.0.1:${server.port}",
            integrity = FakeIntegrity(),
            readTimeoutMs = 5_000
        )

    // Escritura de respuestas HTTP crudas (control total).

    private fun writeHead(out: OutputStream, status: Int, extraHeaders: List<String> = emptyList()) {
        val head = StringBuilder()
        head.append("HTTP/1.1 ").append(status).append(" X\r\n")
        head.append("Content-Type: application/json\r\n")
        for (header in extraHeaders) {
            head.append(header).append("\r\n")
        }
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun writeChunkedHead(out: OutputStream, status: Int) {
        val head = StringBuilder()
        head.append("HTTP/1.1 ").append(status).append(" X\r\n")
        head.append("Content-Type: application/json\r\n")
        head.append("Transfer-Encoding: chunked\r\n")
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun writeChunk(out: OutputStream, data: ByteArray) {
        out.write(data.size.toString(16).toByteArray(Charsets.ISO_8859_1))
        out.write("\r\n".toByteArray(Charsets.ISO_8859_1))
        out.write(data)
        out.write("\r\n".toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun writeChunkEnd(out: OutputStream) {
        out.write("0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    /**
     * Servidor HTTP/1.1 de una sola petición con respuesta escrita a
     * medida. Detecta el cierre de la conexión del cliente con una
     * lectura bloqueante acotada (sin `Thread.sleep`).
     */
    private class RawHttpServer(
        private val verificarCierre: Boolean,
        private val responder: (OutputStream) -> Unit
    ) : Closeable {

        private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        private val cierreDelCliente = CountDownLatch(1)

        val port: Int get() = server.localPort

        fun start() {
            val hilo = Thread {
                try {
                    server.accept().use { socket -> manejar(socket) }
                } catch (_: Exception) {
                    // socket cerrado al terminar la prueba
                }
            }
            hilo.isDaemon = true
            hilo.start()
        }

        private fun manejar(socket: Socket) {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val head = readHead(input)
            // Consumir el cuerpo de la petición (si lo hay): si queda
            // sin leer, la detección de cierre confundiría esos bytes
            // con datos pendientes en lugar de esperar el EOF.
            val length = head.split("\r\n")
                .filter { it.contains(":") }
                .associate {
                    val (clave, valor) = it.split(":", limit = 2)
                    clave.trim().lowercase() to valor.trim()
                }["content-length"]?.toIntOrNull() ?: 0
            var pendientes = length
            val buffer = ByteArray(8 * 1024)
            while (pendientes > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size, pendientes))
                if (n < 0) break
                pendientes -= n
            }
            try {
                responder(output)
            } catch (_: Exception) {
                // Escritura abortada (el cliente se desconectó antes
                // de tiempo): es un cierre correcto del lado cliente.
                cierreDelCliente.countDown()
                return
            }
            if (!verificarCierre) return
            // ¿Cerró el cliente la conexión? Lectura bloqueante
            // acotada: -1 o error de conexión = socket cerrado.
            try {
                socket.soTimeout = 5_000
                if (input.read() < 0) {
                    cierreDelCliente.countDown()
                }
            } catch (_: Exception) {
                cierreDelCliente.countDown()
            }
        }

        /** Espera acotada a que el cliente cierre la conexión. */
        fun awaitClientClose(): Boolean = cierreDelCliente.await(5, TimeUnit.SECONDS)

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
