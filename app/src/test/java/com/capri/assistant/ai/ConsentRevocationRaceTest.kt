
package com.capri.assistant.ai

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
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}")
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
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}")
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
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}")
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
    // 4. Nueva solicitud después de revocar
    // ---------------------------------------------------------------

    @Test
    fun unaSolicitudNuevaDespuesDeRevocarSeBloquea() {
        val worker = worker()
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}")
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
        val client = CapriHttpClient("http://127.0.0.1:${worker.port}")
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
    // Utilidades
    // ---------------------------------------------------------------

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
