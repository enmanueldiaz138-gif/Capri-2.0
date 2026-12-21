package com.capri.assistant.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * PRUEBA DE INTEGRACIÓN REAL app ↔ Worker (hallazgo H1).
 *
 * Comprueba la COMPATIBILIDAD REAL entre los dos componentes:
 *
 *  - el MANEJADOR REAL del Cloudflare Worker (`handleRequest` de
 *    `worker/src/worker.js`), servido por HTTP en 127.0.0.1 por
 *    `worker/test-support/handler-server.mjs`, y
 *  - el CLIENTE REAL de la app (`CapriHttpClient`).
 *
 * La ÚNICA frontera simulada es la llamada a la API de xAI (Grok),
 * inyectada con el mecanismo diseñado del Worker (`deps.fetch`) y
 * con la forma real de su respuesta; sin secretos reales y sin red.
 * El contrato app↔Worker viaja por TCP con el código real de ambos
 * lados: si vuelve a existir una incompatibilidad (como la del
 * hallazgo H1, donde el Worker enviaba `{"text"}` y la app exigía
 * `{"reply","model","origin"}`), ESTA PRUEBA FALLA.
 *
 * Requiere `node` en el PATH (igual que el CI). No despliega nada
 * ni usa secretos reales.
 */
class WorkerIntegrationTest {

    private val processes = mutableListOf<Process>()

    @After
    fun apagarServidores() {
        for (process in processes) {
            process.destroyForcibly()
        }
        processes.clear()
    }

    // ---------------------------------------------------------------
    // Infraestructura de prueba
    // ---------------------------------------------------------------

    private class Server(val endpoint: String)

    /** Arranca el MANEJADOR REAL del Worker y espera a que escuche. */
    private fun start(mode: String, token: String = TEST_TOKEN,
                      grokTimeoutMs: String = "5000", rawBody: String = "{}"): Server {
        val script = locateHandlerServer()
        val process = ProcessBuilder(
            "node", script.absolutePath, mode, token, grokTimeoutMs, rawBody
        )
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        processes.add(process)

        // Bloqueo determinista (sin sleep): se lee la línea de
        // arranque que el servidor imprime al escuchar.
        val line = process.inputStream.bufferedReader().readLine()
        require(line != null && line.startsWith("LISTENING ")) {
            "El servidor de integración no arrancó (modo=$mode)"
        }
        val port = line.removePrefix("LISTENING ").trim().toInt()
        return Server("http://127.0.0.1:$port/")
    }

    private fun locateHandlerServer(): File {
        val candidates = listOf(
            "worker/test-support/handler-server.mjs",
            "../worker/test-support/handler-server.mjs"
        )
        return candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("No se encontró worker/test-support/handler-server.mjs")
    }

    private fun client(endpoint: String, token: String = TEST_TOKEN) =
        CapriHttpClient(endpoint = endpoint, integrity = FakeIntegrity(token))

    private fun solicitud() = AiRequest(
        message = "hola",
        history = listOf(AiTurn(author = AiTurnAuthor.USER, text = "previo")),
        context = "IDENTIDAD: Capri"
    )

    /** POST crudo para inspeccionar el cuerpo exacto del Worker. */
    private fun rawPost(endpoint: String, body: String): Pair<Int, String> {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = 5_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("X-Capri-Integrity-Token", TEST_TOKEN)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream =
                if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: ""
            return code to text
        } finally {
            connection.disconnect()
        }
    }

    // ---------------------------------------------------------------
    // 1-3. Contrato unificado y conversión a Success
    // ---------------------------------------------------------------

    @Test
    fun elContratoDeRespuestaEsElUnificadoReplyModelOrigin() {
        val server = start("ok")
        val (code, body) = rawPost(
            server.endpoint,
            CapriAiJson.encodeRequest(solicitud())
        )

        assertEquals(200, code)
        val reply = CapriAiJson.parseReply(body)
        assertNotNull("El cuerpo del Worker no cumple el contrato unificado: $body", reply)
        assertEquals("saludos desde el motor grok", reply!!.reply)
        assertEquals("grok-4.7", reply.model)
        assertEquals("grok", reply.origin)

        // El contrato son exactamente reply/model/origin: la forma
        // antigua {"text"} jamás debe volver (regresión de H1).
        assertTrue("Falta \"reply\" en: $body", body.contains("\"reply\""))
        assertTrue("Falta \"model\" en: $body", body.contains("\"model\""))
        assertTrue("Falta \"origin\" en: $body", body.contains("\"origin\""))
    }

    @Test
    fun unaRespuestaValidaDelWorkerSeConvierteEnSuccessEnLaApp() {
        val server = start("ok")
        val result = client(server.endpoint).ask(solicitud())

        assertTrue(
            "Se esperaba Success y llegó: $result",
            result is AiResult.Success
        )
        assertEquals("saludos desde el motor grok", (result as AiResult.Success).text)
    }

    @Test
    fun elMensajeElHistorialYElContextoLleganALaFronteraGrok() {
        val server = start("ok")
        client(server.endpoint).ask(solicitud())

        val (code, body) = rawPost(server.endpoint, CapriAiJson.encodeRequest(solicitud()))
        assertEquals(200, code)

        // La captura de la frontera xAI (última llamada) contiene el
        // mensaje, el historial y el contexto reales del AiRequest.
        val connection = URL(server.endpoint + "__captured").openConnection() as HttpURLConnection
        try {
            assertEquals(200, connection.responseCode)
            val captured = connection.inputStream.use {
                it.readBytes().toString(Charsets.UTF_8)
            }
            assertTrue(captured.contains("https://api.x.ai/"))
            assertTrue("Sin Authorization hacia xAI: $captured",
                captured.contains("Bearer clave-de-prueba-no-real"))
            assertTrue(captured.contains("hola"))
            assertTrue(captured.contains("previo"))
            assertTrue(captured.contains("IDENTIDAD"))
        } finally {
            connection.disconnect()
        }
    }

    // ---------------------------------------------------------------
    // 4-5. Rechazo de cuerpos malformados y de orígenes ajenos
    // ---------------------------------------------------------------

    @Test
    fun losCuerposFueraDelContratoSeRechazan() {
        // Incluye la FORMA ANTIGUA {"text"} (regresión de H1): el
        // cliente jamás debe aceptarla como respuesta válida.
        val ilegales = listOf(
            "{\"text\":\"hola desde grok\"}",
            "{\"reply\":123,\"origin\":\"grok\"}",
            "{\"origin\":\"grok\"}",
            "{\"reply\":\"hola\"}",
            "{}",
            "no-es-json"
        )
        for (raw in ilegales) {
            val server = start("raw", rawBody = raw)
            val result = client(server.endpoint).ask(solicitud())
            assertTrue(
                "El cuerpo fuera de contrato fue aceptado ($raw): $result",
                result is AiResult.InvalidResponse
            )
        }
    }

    @Test
    fun elOrigenQueNoEsGrokNuncaSePresentaComoMotorExterno() {
        val falsos = listOf(
            "{\"reply\":\"texto del fallback\",\"model\":\"local\",\"origin\":\"fallback\"}",
            "{\"reply\":\"texto\",\"model\":\"x\",\"origin\":\"grok-falso\"}"
        )
        for (raw in falsos) {
            val server = start("raw", rawBody = raw)
            val result = client(server.endpoint).ask(solicitud())
            assertTrue(
                "Un origen que no es Grok se aceptó como respuesta ($raw): $result",
                result is AiResult.InvalidResponse
            )
        }
    }

    // ---------------------------------------------------------------
    // 6. Errores del Worker
    // ---------------------------------------------------------------

    @Test
    fun losErroresDelWorkerSeTraducenSinExitoYSinExcepciones() {
        // Fallo del motor: 502 genérico.
        val fallo = client(start("upstream-error").endpoint).ask(solicitud())
        assertTrue(fallo is AiResult.HttpError)
        assertEquals(502, (fallo as AiResult.HttpError).code)

        // Respuesta vacía de Grok: 502.
        val vacia = client(start("empty").endpoint).ask(solicitud())
        assertTrue(vacia is AiResult.HttpError)
        assertEquals(502, (vacia as AiResult.HttpError).code)

        // Timeout de Grok: 504 (el Worker responde antes que el
        // timeout de lectura del cliente).
        val lento = client(start("hang", grokTimeoutMs = "400").endpoint).ask(solicitud())
        assertTrue(lento is AiResult.HttpError)
        assertEquals(504, (lento as AiResult.HttpError).code)

        // Token incorrecto: 401, jamás se acepta como respuesta.
        val servidor = start("ok")
        val sinAcceso = client(servidor.endpoint, token = "token-incorrecto").ask(solicitud())
        assertTrue(sinAcceso is AiResult.HttpError)
        assertEquals(401, (sinAcceso as AiResult.HttpError).code)
    }

    companion object {
        /** Token de PRUEBA (no es un secreto real; el Worker de las
         *  pruebas lo exige para validar la puerta de acceso). */
        private const val TEST_TOKEN: String = "token-de-prueba-no-real"
    }
}
