package com.capri.assistant.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cliente HTTP Android del puente Cloudflare Worker (Etapa 3).
 *
 * Implementa [CapriAiClient] tal y como lo definen los contratos
 * de Etapa 1, sin modificarlos:
 *
 * - Envía peticiones POST JSON (`message`, `history`, `context`)
 *   y interpreta las respuestas del Worker.
 * - Un texto válido (no vacío y como máximo [MAX_REPLY_LENGTH]
 *   caracteres) se devuelve como [AiResult.Success].
 * - [AiResult.Timeout] si no hay respuesta a tiempo,
 *   [AiResult.NetworkError] ante fallos de conexión,
 *   [AiResult.HttpError] con el código ante respuestas HTTP de
 *   error y [AiResult.InvalidResponse] ante respuestas vacías,
 *   malformadas o fuera de contrato. Nunca se lanzan excepciones
 *   por fallos de red o de servidor.
 *
 * HILO PRINCIPAL: el contrato es de ejecución bloqueante; los
 * llamadores deben ejecutar [ask] fuera del hilo principal. Como
 * defensa, [ask] se niega a ejecutarse en un hilo llamado "main"
 * (el hilo principal de Android) en lugar de congelar la interfaz.
 *
 * CANCELACIÓN: [cancelPending] interrumpe las solicitudes en
 * vuelo; [ask] termina entonces lanzando
 * [java.util.concurrent.CancellationException] (una cancelación
 * solicitada por el llamador no es un fallo de red ni de servidor
 * y por eso no se codifica como [AiResult]). La instancia sigue
 * siendo utilizable después de una cancelación.
 *
 * HONESTIDAD DE ORIGEN: el Worker puede responder con
 * `origin: "fallback"` (su fallback local cuando Grok falla).
 * Ese texto NUNCA se acepta como [AiResult.Success]: se traduce a
 * [AiResult.InvalidResponse] para que el usuario vea el fallback
 * LOCAL de Capri marcado como [CapriReplyOrigin.LOCAL_ENGINE],
 * nunca como respuesta del motor externo.
 *
 * SEGURIDAD (Etapa 9.7): la autenticación es la verificación de
 * Play Integrity de Google. Cada solicitud viaja con un token
 * Standard Integrity en la cabecera `X-Capri-Integrity-Token`,
 * comprometido con el hash SHA-256 del cuerpo EXACTO enviado; el
 * Worker lo verifica contra Google (paquete oficial, licencia,
 * integridad del dispositivo y hash coincidente) y solo entonces
 * la acepta. APP_TOKEN/X-Capri-Token fueron ELIMINADOS. LIMITACIÓN
 * DOCUMENTADA (para revisión): la verificación es estadística (lo
 * que Google puede afirmar de la app y el dispositivo en el momento
 * de la solicitud), no una identidad criptográfica por instalación;
 * los dispositivos comprometidos pueden no obtener token y entonces
 * la app continúa SOLO con el motor local. El APK no contiene
 * credenciales de Google; la clave de Grok (`GROK_API_KEY`) nunca
 * aparece en la app.
 *
 * PRIVACIDAD: esta clase no registra nada en logs (ni mensajes,
 * ni historial, ni contexto, ni respuestas, ni tokens). Las
 * respuestas de error del servidor no se leen ni se conservan.
 */
class CapriHttpClient(
    endpoint: String,
    /**
     * Fuente de tokens de Play Integrity (Etapa 9.7). Sin fuente o
     * sin token, la solicitud NO se transmite (fail-closed) y el
     * resultado es [AiResult.NetworkError].
     */
    private val integrity: CapriIntegrityTokenSource? = null,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000
) : CapriAiClient {

    private val target: URL = validateEndpoint(endpoint)

    /**
     * Coordinador COMPARTIDO con el consentimiento externo
     * ([ConsentGatedClient]): su monitor único serializa el cambio
     * efectivo del consentimiento, el permiso de inicio de escritura
     * y las marcas de cancelación — sin ventanas entre componentes.
     */
    internal val coordinator = ConsentTransmissionCoordinator()

    private val activeCalls = mutableListOf<Call>()

    /**
     * Contador de cancelaciones: toda llamada lo captura al
     * empezar y lo re-verifica antes de transmitir. Si aumentó
     * (hubo un cancelPending), la solicitud se aborta SIN
     * transmitir nada. Cierra el hueco entre el registro de la
     * llamada y el envío.
     */
    private val cancelCount = AtomicInteger(0)

    /**
     * Guardia de transmisión (consentimiento externo). Se invoca
     * al inicio de [ask], ANTES de abrir la conexión; comprueba y
     * marca la solicitud como iniciada de forma atómica respecto
     * de la revocación, y devuelve el BOLETO de consentimiento de
     * la solicitud (el epoch que autorizó su inicio), que se
     * conserva en la [Call] hasta que termina. Si lanza
     * [CancellationException], no se transmite nada.
     *
     * Solo lo asigna [ConsentGatedClient]; en su ausencia no hay
     * guardia.
     */
    @Volatile
    internal var sendGuard: (() -> Long)? = null

    /**
     * Precondición de SOLICITUD por turno (cancelación del turno).
     * La ViewModel la instala para que una tarea cuyo turno ya fue
     * cancelado (STOP, sustitución o limpieza de sesión) jamás
     * comience una llamada nueva. Se evalúa en el MISMO paso
     * crítico que la captura del contador de cancelaciones (el
     * inicio real de la llamada, bajo el monitor del coordinador):
     * o el turno ya está cancelado y la solicitud no llega a
     * iniciarse, o la llamada se inicia antes y queda cubierta por
     * el mecanismo de cancelación en vuelo. Si no está asignada
     * (usos directos del cliente), no restringe nada.
     */
    @Volatile
    internal var requestPrecondition: (() -> Boolean)? = null

    /**
     * Costura de PRUEBA (solo tests): entrada de
     * [markPendingCancels], ANTES de adquirir su monitor interno.
     * Cuando el ViewModel registra la cancelación dentro de su
     * sección atómica, esta costura se ejecuta con el monitor
     * COMPARTIDO ya retenido. Nunca se asigna en producción.
     */
    internal var testHookBeforeMarkCancels: (() -> Unit)? = null

    // Costuras de PRUEBA (solo tests): pausas deterministas para
    // reproducir carreras de revocación. Nunca se asignan en
    // producción.
    internal var testHookAfterGuard: (() -> Unit)? = null
    internal var testHookAfterRegister: (() -> Unit)? = null

    /**
     * Costura JUSTO ANTES de obtener el outputStream: reproduce la
     * ventana residual entre la comprobación de cancelación y la
     * apertura efectiva de la transmisión (hallazgo MEDIO de la
     * auditoría de 7a8a62f).
     */
    internal var testHookBeforeStream: (() -> Unit)? = null

    /** Costura inmediatamente antes de escribir el cuerpo. */
    internal var testHookBeforeWrite: (() -> Unit)? = null

    /**
     * Costura EXACTAMENTE DESPUÉS de la última comprobación de
     * cancelación y ANTES de autorizar el inicio de escritura: la
     * ventana donde la revocación aún puede ganar el permiso.
     */
    internal var testHookBeforeWriteAuthorize: (() -> Unit)? = null

    /**
     * Costura con el inicio de escritura YA autorizado, justo antes
     * de escribir. Detecta además que el código llegó al inicio de
     * escritura.
     */
    internal var testHookAfterWriteAuthorize: (() -> Unit)? = null
    internal var testHookDuringWrite: (() -> Unit)? = null

    /** Llamada HTTP en vuelo, para poder cancelarla. */
    private class Call(
        val connection: HttpURLConnection,
        /**
         * Boleto de consentimiento de ESTA solicitud: el epoch que
         * autorizó su inicio. La autorización de escritura exige que
         * siga vigente ([ConsentTransmissionCoordinator.keepsOriginalConsent]).
         */
        val consentTicket: Long?
    ) {
        @Volatile
        var cancelled: Boolean = false

        /**
         * Protocolo de INICIO DE ESCRITURA: [WRITE_ARMED] →
         * [WRITE_AUTHORIZED] lo concede el escritor (inicio de
         * escritura); [WRITE_ARMED] → [WRITE_ABORTED] lo gana la
         * revocación (el cuerpo jamás se escribe). El CAS ocurre bajo
         * el mismo lock que [cancelPending].
         */
        val writeStartState = AtomicInteger(WRITE_ARMED)
    }

    override fun ask(request: AiRequest): AiResult {
        checkNotMainThread()

        val payload = CapriAiJson.encodeRequest(request).toByteArray(Charsets.UTF_8)
        var call: Call? = null
        try {
            // El contador de cancelaciones se captura AL INICIO y en
            // el MISMO paso crítico (monitor del coordinador) que la
            // precondición del turno y que las marcas de
            // cancelPending(): la llamada queda linealizada como
            // "iniciada antes" (toda cancelación posterior se detecta
            // por la diferencia del contador) o "iniciada después" (y
            // entonces la precondición ya ve el turno cancelado y la
            // solicitud NO llega a iniciarse jamás).
            val cancelsAtEntry = synchronized(coordinator.monitor) {
                if (requestPrecondition?.invoke() == false) {
                    throw CancellationException("Turno obsoleto: solicitud cancelada")
                }
                cancelCount.get()
            }

            // Punto atómico del consentimiento: marca la solicitud
            // como iniciada, devuelve su BOLETO (la generación de
            // consentimiento que autorizó el inicio) y la aborta si
            // hubo revocación.
            val consentTicket: Long? = sendGuard?.invoke()
            testHookAfterGuard?.invoke()

            // Etapa 9.7: token Standard Integrity comprometido con el
            // hash SHA-256 del cuerpo EXACTO que se enviará. Sin
            // token (o sin fuente) la solicitud NO se transmite.
            val integrityToken = integrity
                ?.tokenFor(CapriIntegrity.requestHashOf(payload))
                ?: return AiResult.NetworkError

            call = openCall(payload.size, consentTicket, integrityToken)
            testHookAfterRegister?.invoke()

            checkNotCancelled(call, cancelsAtEntry)

            writePayload(call, cancelsAtEntry, payload)
            return readOutcome(call)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (timeout: SocketTimeoutException) {
            if (call?.cancelled == true) throw CancellationException("Solicitud cancelada")
            return AiResult.Timeout
        } catch (interrupted: InterruptedIOException) {
            if (call?.cancelled == true || Thread.interrupted()) {
                throw CancellationException("Solicitud cancelada")
            }
            return AiResult.Timeout
        } catch (io: IOException) {
            if (call?.cancelled == true || Thread.currentThread().isInterrupted) {
                throw CancellationException("Solicitud cancelada")
            }
            return AiResult.NetworkError
        } catch (unexpected: Exception) {
            // Política de tolerancia a fallos: jamás excepciones
            // hacia el llamador por un problema de red o servidor.
            // Si la llamada estaba cancelada, cualquier excepción
            // posterior es la consecuencia de la cancelación.
            if (call?.cancelled == true || Thread.currentThread().isInterrupted) {
                throw CancellationException("Solicitud cancelada")
            }
            return AiResult.InvalidResponse
        } finally {
            call?.let {
                unregister(it)
                it.connection.disconnect()
            }
        }
    }

    /**
     * Cancela las solicitudes en vuelo. Las llamadas a [ask]
     * correspondientes terminan con
     * [java.util.concurrent.CancellationException], y toda
     * llamada que aún no haya transmitido se aborta sin enviar
     * nada (ver [cancelCount] y el permiso de inicio de escritura).
     *
     * Fase 1 ([markPendingCancels], bajo el monitor compartido:
     * estado) + fase 2 (desconexiones: I/O fuera de todo lock).
     */
    fun cancelPending() {
        for (disconnect in markPendingCancels()) {
            disconnect()
        }
    }

    /**
     * Fase de ESTADO de la cancelación: incrementa el contador y
     * marca las llamadas en vuelo (cancelled, ARMED→ABORTED) en la
     * MISMA sección crítica que la precondición de inicio de
     * solicitud y que el permiso de escritura. Devuelve las
     * acciones de desconexión (I/O), que el llamador debe ejecutar
     * FUERA de todo lock.
     *
     * El ViewModel la invoca dentro de su sección atómica de
     * invalidación del turno: invalidación y marca quedan
     * serializadas y ninguna solicitud puede autorizar su escritura
     * entre ambas.
     */
    internal fun markPendingCancels(): List<() -> Unit> {
        // Costura de prueba: entrada, ANTES del monitor interno.
        testHookBeforeMarkCancels?.invoke()
        val calls = synchronized(coordinator.monitor) {
            // El incremento y las marcas ocurren en el MISMO monitor
            // que el cambio de consentimiento y la concesión del
            // inicio de escritura.
            cancelCount.incrementAndGet()
            val snapshot = activeCalls.toList()
            for (call in snapshot) {
                call.cancelled = true
                // Si el inicio de escritura aún no fue autorizado,
                // queda ABORTED para siempre: esa solicitud jamás
                // escribirá su cuerpo.
                call.writeStartState.compareAndSet(WRITE_ARMED, WRITE_ABORTED)
            }
            snapshot
        }
        // I/O (disconnect) fuera de cualquier lock: se devuelve como
        // acción para que el llamador lo ejecute cuando proceda.
        return calls.map { call -> { call.connection.disconnect() } }
    }

    // ---------------------------------------------------------------
    // Internos
    // ---------------------------------------------------------------

    private fun openCall(
        contentLength: Int,
        consentTicket: Long?,
        integrityToken: String
    ): Call {
        val connection = target.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.instanceFollowRedirects = false
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("X-Capri-Integrity-Token", integrityToken)
        connection.setFixedLengthStreamingMode(contentLength)
        val call = Call(connection, consentTicket)
        synchronized(coordinator.monitor) { activeCalls.add(call) }
        return call
    }

    private fun writePayload(call: Call, cancelsAtEntry: Int, payload: ByteArray) {
        val beforeStream = testHookBeforeStream
        val beforeWrite = testHookBeforeWrite
        val beforeAuthorize = testHookBeforeWriteAuthorize
        val afterAuthorize = testHookAfterWriteAuthorize
        val duringWrite = testHookDuringWrite

        // Costura de prueba: ventana residual ANTES de abrir la
        // transmisión. Una cancelación que llegue aquí debe impedir
        // que el cuerpo se envíe.
        beforeStream?.invoke()

        // Re-verificación inmediata: si llegó una cancelación tras la
        // comprobación previa (hueco check→apertura), se aborta ANTES
        // de conectar: ni conexión ni cuerpo.
        checkNotCancelled(call, cancelsAtEntry)

        call.connection.outputStream.use { out ->
            // Con el outputStream abierto la conexión existe y
            // disconnect() siempre surte efecto. Si la revocación
            // llegó durante la apertura, abortamos antes de escribir
            // el cuerpo (a lo sumo salieron cabeceras HTTP).
            beforeWrite?.invoke()
            checkNotCancelled(call, cancelsAtEntry)

            // Costura: la última comprobación ya pasó y el inicio de
            // escritura todavía NO está autorizado. Una revocación
            // que llegue aquí debe ganar el permiso y dejar el cuerpo
            // sin escribir.
            beforeAuthorize?.invoke()

            // PERMISO DE INICIO DE ESCRITURA, serializado con la
            // revocación: o la revocación marca ABORTED primero y el
            // cuerpo jamás se escribe (garantía estructural, sin
            // depender del comportamiento de disconnect() frente a
            // write()), o este permiso gana primero y la revocación
            // cancela la solicitud en curso por el mecanismo
            // existente. El lock solo protege estado: jamás se
            // mantiene durante I/O.
            authorizeWriteStart(call, cancelsAtEntry)

            // Costura: inicio de escritura YA autorizado, aún sin
            // escribir (orden contrario: la revocación llega después).
            afterAuthorize?.invoke()

            if (duringWrite == null) {
                out.write(payload)
            } else {
                // Costura de prueba: pausa a mitad del envío.
                val mitad = (payload.size / 2).coerceAtLeast(1)
                out.write(payload, 0, mitad)
                duringWrite()
                checkNotCancelled(call, cancelsAtEntry)
                out.write(payload, mitad, payload.size - mitad)
            }
        }
    }

    /**
     * PERMISO DE INICIO DE ESCRITURA: serializa el inicio efectivo
     * de la escritura respecto de la revocación ([cancelPending] y,
     * sobre todo, del CAMBIO DE CONSENTIMIENTO de
     * [ConsentGatedClient]). Si la revocación llegó primero — aunque
     * la cancelación del cliente aún no se haya completado —, lanza
     * [CancellationException] y el cuerpo NUNCA se escribe. Si este
     * permiso gana primero, la escritura comienza y la revocación
     * cancela la llamada en curso por los medios existentes.
     */
    private fun authorizeWriteStart(call: Call, cancelsAtEntry: Int) {
        synchronized(coordinator.monitor) {
            // El consentimiento y el estado de la llamada se comprueban
            // en el MISMO paso crítico que el cambio de consentimiento
            // (monitor del coordinador): orden inequívoco, sin ventana
            // entre la revocación y esta autorización. El boleto de la
            // solicitud debe seguir vigente: una revocación seguida de
            // una nueva concesión NUNCA rehabilita esta solicitud.
            val revocado = !coordinator.keepsOriginalConsent(call.consentTicket) ||
                call.cancelled || cancelCount.get() != cancelsAtEntry
            val concedido = !revocado &&
                call.writeStartState.compareAndSet(WRITE_ARMED, WRITE_AUTHORIZED)
            if (!concedido) {
                call.writeStartState.set(WRITE_ABORTED)
                call.cancelled = true
                throw CancellationException("Solicitud cancelada antes de escribir")
            }
        }
    }

    /**
     * Aborta si la llamada fue cancelada o si llegó un
     * [cancelPending] desde que empezó ([cancelsAtEntry]): lanza
     * [CancellationException] sin transmitir el cuerpo. La
     * cancelación nunca se convierte en error de red.
     */
    private fun checkNotCancelled(call: Call, cancelsAtEntry: Int) {
        if (call.cancelled || cancelCount.get() != cancelsAtEntry) {
            call.cancelled = true
            throw CancellationException("Solicitud cancelada antes de transmitir")
        }
    }

    private fun readOutcome(call: Call): AiResult {
        val code = call.connection.responseCode
        if (code !in 200..299) {
            // No se leen cuerpos de error: solo el código.
            runCatching { call.connection.errorStream?.close() }
            return AiResult.HttpError(code)
        }

        val body = readBodyCapped(call.connection) ?: return AiResult.InvalidResponse
        val reply = CapriAiJson.parseReply(body) ?: return AiResult.InvalidResponse

        // Contrato de Etapa 1 + honestidad de origen.
        if (reply.reply.isEmpty() || reply.reply.length > MAX_REPLY_LENGTH) {
            return AiResult.InvalidResponse
        }
        if (reply.origin != ORIGIN_GROK) {
            // Fallback del Worker: nunca se presenta como respuesta
            // del motor externo.
            return AiResult.InvalidResponse
        }
        return AiResult.Success(reply.reply)
    }

    /** Lee el cuerpo con un tope de bytes; `null` si excede el tope. */
    private fun readBodyCapped(connection: HttpURLConnection): String? {
        val declared = connection.contentLengthLong
        if (declared > MAX_RESPONSE_BYTES) return null
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_RESPONSE_BYTES) return null
                out.write(buffer, 0, read)
            }
        }
        // Un cuerpo MÁS CORTO que su Content-Length declarado es una
        // respuesta incompleta (framing HTTP violado): jamás se
        // acepta como válida, aunque el prefijo sea JSON correcto.
        if (declared >= 0 && out.size() < declared) return null
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    private fun unregister(call: Call) {
        synchronized(coordinator.monitor) { activeCalls.remove(call) }
    }

    private fun checkNotMainThread() {
        check(Thread.currentThread().name != MAIN_THREAD_NAME) {
            "ask() debe ejecutarse fuera del hilo principal"
        }
    }

    companion object {
        /** Inicio de escritura armado (sin autorizar). */
        private const val WRITE_ARMED: Int = 0

        /** Inicio de escritura autorizado: la escritura puede comenzar. */
        private const val WRITE_AUTHORIZED: Int = 1

        /** La revocación ganó antes de autorizar: jamás se escribe. */
        private const val WRITE_ABORTED: Int = 2
        /**
         * Endpoint de referencia NO funcional (RFC 2606): la
         * Etapa 4 debe sustituirlo por la URL real del Worker
         * desplegado. No se usa ninguna URL funcional inventada.
         */
        const val PLACEHOLDER_ENDPOINT: String = "https://worker.example.invalid"

        /** Origen que el Worker indica cuando respondió Grok. */
        private const val ORIGIN_GROK: String = "grok"

        /** Nombre del hilo principal de Android. */
        private const val MAIN_THREAD_NAME: String = "main"

        /** Tope de bytes del cuerpo de respuesta (defensa de memoria). */
        private const val MAX_RESPONSE_BYTES: Int = 64 * 1024

        /**
         * Valida el endpoint: HTTPS obligatorio (HTTP solo en
         * loopback, como costura para pruebas locales) y sin
         * credenciales embebidas en la URL.
         */
        internal fun validateEndpoint(raw: String): URL {
            val url = try {
                URL(raw)
            } catch (error: Exception) {
                throw IllegalArgumentException("URL de endpoint inválida")
            }
            require(url.userInfo == null) {
                "La URL del endpoint no debe contener credenciales"
            }
            val isHttps = url.protocol == "https"
            val isLoopback = url.protocol == "http" && url.host in LOOPBACK_HOSTS
            require(isHttps || isLoopback) {
                "El endpoint debe usar HTTPS (HTTP solo se admite en loopback para pruebas)"
            }
            return url
        }

        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]")
    }
}
