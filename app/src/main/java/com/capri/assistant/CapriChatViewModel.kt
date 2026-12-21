
package com.capri.assistant

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import com.capri.assistant.ai.AiRequest
import com.capri.assistant.ai.AiResult
import com.capri.assistant.ai.CapriAiClient
import com.capri.assistant.ai.CapriAiConfig
import com.capri.assistant.ai.CapriEngine
import com.capri.assistant.ai.CapriHttpClient
import com.capri.assistant.ai.CapriIntegrityTokenSource
import com.capri.assistant.ai.PlayIntegrityTokenSource
import com.capri.assistant.ai.CapriReplyOrigin
import com.capri.assistant.ai.ConsentGatedClient
import com.capri.assistant.ai.ExternalOutcome
import com.capri.assistant.core.CapriCore
import com.capri.assistant.core.CapriTurn
import com.capri.assistant.core.ReplyCommitGuard
import com.capri.assistant.expression.CapriExpressionState
import com.capri.assistant.voice.AndroidTtsEngine
import com.capri.assistant.voice.CapriVoice
import com.capri.assistant.voice.CapriVoiceEngine
import com.capri.assistant.voice.NoVoiceEngine
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicLong

/**
 * MODELO DEL CHAT DE CAPRI.
 *
 * Un mensaje del usuario y una respuesta de Capri.
 */

enum class ChatAuthor {
    USER,
    CAPRI
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val author: ChatAuthor,
    val text: String,
    val mood: CapriMood? = null,
    val expression: CapriExpressionState? = null,
    /**
     * Origen real de la respuesta: la aplicación puede distinguir
     * en todo momento el motor local del motor externo. Un fallback
     * local jamás aparece como respuesta del motor externo.
     */
    val origin: CapriReplyOrigin? = null
)

/**
 * ESTADO DE LA SESIÓN DE CONVERSACIÓN.
 *
 * Vive en un ViewModel: el historial sobrevive a la recreación
 * de la Activity (rotación de pantalla y otros cambios de
 * configuración), pero es memoria volátil — NO hay persistencia
 * permanente ni se conservan conversaciones entre reinicios de
 * la aplicación. La memoria permanente pertenece a una etapa
 * posterior.
 *
 * La generación de respuestas se delega en CapriCore.generateReply:
 * una sola respuesta por turno, con la voz de la personalidad y la
 * expresión reconciliada por el núcleo.
 *
 * CONCURRENCIA (Etapa 4): CapriCore.generateReply es síncrono y
 * CapriHttpClient.ask() es bloqueante, así que la generación se
 * ejecuta SIEMPRE fuera del hilo principal y el resultado se
 * publica en el hilo principal. Reglas:
 *
 * - Un solo turno en vuelo: un mensaje nuevo SUSTITUYE a la
 *   solicitud pendiente (se cancela y su resultado se descarta);
 *   solo el turno más reciente recibe respuesta. Así un resultado
 *   antiguo jamás sobrescribe ni se cuela en la conversación nueva.
 * - STOP y la limpieza de sesión cancelan la solicitud en vuelo y
 *   su resultado se descarta (la cancelación se propaga hasta el
 *   cliente y no se convierte en fallback).
 * - INVARIANTE (Etapa 6.4, A″): una respuesta forma parte del
 *   contexto-historial SI Y SOLO SI ha sido publicada. El registro
 *   en el contexto y la publicación son una sola operación atómica
 *   respecto de la invalidación del turno: una respuesta descartada
 *   jamás contamina el historial de solicitudes posteriores.
 * - Nunca se registran en logs mensajes, historial, contexto ni
 *   respuestas.
 */
class CapriChatViewModel(
    /**
     * Motor de inteligencia externo (para pruebas o inyección
     * explícita). Si es null, se construye desde [CapriAiConfig]
     * solo cuando hay endpoint configurado; sin endpoint la
     * conexión queda DESACTIVADA y todo es motor local.
     */
    private val aiClientOverride: CapriAiClient? = null,
    /**
     * Ejecutor de la generación de respuestas. Por defecto, un
     * hilo de fondo propio. Las pruebas pueden inyectar un
     * ejecutor directo para comportamiento determinista.
     */
    executor: Executor? = null,
    /**
     * Fuente de tokens de Play Integrity (inyección explícita para
     * pruebas). Por defecto se construye la real desde [appContext].
     */
    private val integrityOverride: CapriIntegrityTokenSource? = null,
    /**
     * Contexto de aplicación, inyectado de forma segura por la
     * Activity para construir el proveedor real de integridad.
     * Nunca se guarda más allá del proveedor de tokens (que vive
     * solo en memoria). Null en pruebas.
     */
    private val appContext: android.content.Context? = null,
    /**
     * Motor de voz TTS (inyección explícita para pruebas). Por
     * defecto se construye el real desde [appContext]; sin contexto,
     * la voz queda desactivada.
     */
    private val voiceEngineOverride: CapriVoiceEngine? = null
) : ViewModel() {

    /**
     * Cliente externo sin envolver (null = conexión no
     * configurada: por defecto, sin endpoint, no hay cliente).
     */
    private val rawClient: CapriAiClient? =
        aiClientOverride ?: buildConfiguredClient()

    /**
     * Voz de CAPRI (TTS LOCAL del dispositivo, Etapa 9.9A).
     * DESACTIVADA por defecto. Solo locuta las respuestas reales de
     * Capri; no modifica textos, identidad ni historial.
     */
    val voice: CapriVoice = CapriVoice(
        voiceEngineOverride
            ?: appContext?.let { AndroidTtsEngine(it) }
            ?: NoVoiceEngine
    )

    /**
     * Consentimiento explícito del usuario para usar el motor
     * externo. Por defecto DESACTIVADO. VOLÁTIL de sesión: no
     * persiste entre reinicios de la aplicación (decisión
     * documentada en [ConsentGatedClient] y en el aviso
     * EXTERNAL_CONSENT_NOTICE).
     */
    val externalConsent = mutableStateOf(false)

    /** Motor activo visible: LOCAL o GROK. */
    val activeEngine = mutableStateOf(CapriEngine.LOCAL)

    /** Solicitud de respuesta en curso (estados de espera). */
    val isWaiting = mutableStateOf(false)

    /**
     * Cliente efectivo: SIEMPRE decorado con el consentimiento.
     * Sin consentimiento explícito, ninguna solicitud sale del
     * dispositivo y todo se genera con el motor local.
     */
    private val aiClient: ConsentGatedClient? = rawClient?.let { raw ->
        ConsentGatedClient(delegate = raw)
    }

    /** Hay cliente externo disponible (endpoint configurado o inyectado). */
    val externalAvailable: Boolean = rawClient != null

    val core = CapriCore(
        aiClient = aiClient?.let { gate -> GenerationGuardedClient(gate) }
    )

    val messages = mutableStateListOf<ChatMessage>()

    val expression =
        mutableStateOf(CapriExpressionState.NORMAL)

    val status =
        mutableStateOf("Sistemas en línea.")

    private val ownsExecutor = executor == null
    private val replyExecutor: Executor = executor
        ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "capri-reply").apply { isDaemon = true }
        }

    /** Generación actual: los resultados antiguos se descartan. */
    private val generation = AtomicLong(0)

    /**
     * Generación del turno EN CURSO por hilo de ejecución. Cada
     * tarea de respuesta publica aquí su generación antes de
     * llamar a [CapriCore.generateReply]; la solicitud externa se
     * rechaza si esa generación ya no es la vigente (STOP,
     * sustitución o limpieza de sesión). Así una tarea cancelada
     * u obsoleta jamás inicia una petición externa.
     */
    private val turnGeneration = ThreadLocal<Long?>()

    /**
     * Monitor COMPARTIDO con la capa de transmisión (el del
     * coordinador del consentimiento cuando hay cliente HTTP real):
     * el "kill" del turno ([supersedePending]) y la precondición
     * que autoriza el inicio de una solicitud se excluyen
     * mutuamente sobre este ÚNICO monitor. Sin coordinadores
     * independientes: no hay orden de adquisición que invertir.
     */
    private val turnMonitor: Any =
        (rawClient as? CapriHttpClient)?.coordinator?.monitor ?: Any()

    /** ¿El turno del hilo actual sigue siendo el vigente? */
    private fun turnIsCurrent(): Boolean {
        val mine = turnGeneration.get()
        return mine != null && mine == generation.get()
    }

    /**
     * Guardia de COMMIT de respuesta (H5/D2): serializa la validación
     * de vigencia del turno y el registro de la respuesta en el
     * núcleo frente a la invalidación de [supersedePending] (mismo
     * [turnMonitor], el monitor sobre el que se incrementa la
     * generación). Sin I/O en la sección crítica.
     */
    private val replyCommitGuard = ReplyCommitGuard(
        lock = turnMonitor,
        isTurnCurrent = { turnIsCurrent() }
    )

    /**
     * Costura de PRUEBA (solo tests): punto inmediatamente ANTES
     * de iniciar la solicitud externa ([CapriAiClient.ask]), para
     * reproducir la ventana entre el inicio de la tarea y la
     * petición. Nunca se asigna en producción.
     */
    internal var testHookBeforeExternalRequest: (() -> Unit)? = null

    /**
     * Costura de PRUEBA (solo tests): punto DESPUÉS de validar la
     * generación del turno e inmediatamente ANTES de entrar al gate
     * de consentimiento. Reproduce la ventana entre la comprobación
     * de generación y la entrada al cliente. Nunca se asigna en
     * producción.
     */
    internal var testHookBeforeGateEntry: (() -> Unit)? = null

    /**
     * Costura de PRUEBA (solo tests): punto DESPUÉS de generar el
     * turno (respuesta ya comprometida en el núcleo) e
     * inmediatamente ANTES de publicarlo. Reproduce la ventana entre
     * el commit de la respuesta y la publicación. Nunca se asigna en
     * producción.
     */
    internal var testHookAfterGenerate: (() -> Unit)? = null

    /**
     * Costura de PRUEBA (solo tests): DENTRO de la sección crítica de
     * publicación (monitor del turno retenido, generación ya
     * validada). Reproduce el orden "la publicación gana". Nunca se
     * asigna en producción.
     */
    internal var testHookDuringPublish: (() -> Unit)? = null

    /**
     * Costura de PRUEBA (solo tests): en [stopActions], justo DESPUÉS
     * de evaluar si hay una solicitud en vuelo y ANTES de invalidar el
     * turno. Fija de forma determinista el instante de esa
     * comprobación. Nunca se asigna en producción.
     */
    internal var testHookAfterInFlightCheck: (() -> Unit)? = null

    private val lock = Any()
    private var pendingReply: FutureTask<*>? = null

    init {
        addGreeting()
        // La precondición por turno se instala en el cliente de
        // transmisión real: su validación ocurre en el inicio real
        // de cada solicitud (atómica con el contador de
        // cancelaciones), cerrando la ventana entre la
        // comprobación de generación y la entrada al cliente.
        val raw = rawClient
        if (raw is CapriHttpClient) {
            raw.requestPrecondition = { turnIsCurrent() }
        }
    }

    private fun addGreeting() {
        messages.add(
            ChatMessage(
                author = ChatAuthor.CAPRI,
                text = "Sistemas en línea. Soy Capri, tu asistente digital. " +
                    "Todavía estoy evolucionando, así que no esperes " +
                    "que haga magia... todavía.",
                mood = CapriMood.NORMAL,
                expression = CapriExpressionState.NORMAL
            )
        )
    }

    /**
     * Procesa el mensaje del usuario y añade la respuesta
     * única de Capri al historial.
     *
     * La generación corre en segundo plano: este método no
     * bloquea el hilo principal (no espera la red ni el modelo).
     */
    fun sendMessage(text: String) {

        val trimmed = text.trim()

        if (trimmed.isEmpty()) return

        messages.add(
            ChatMessage(author = ChatAuthor.USER, text = trimmed)
        )

        // Un mensaje nuevo sustituye la solicitud en vuelo: la
        // anterior se cancela y su resultado nunca se publica.
        val myGeneration = supersedePending()

        // Estados de conexión y espera (sin datos sensibles).
        isWaiting.value = true
        status.value = if (externalEngineReady()) {
            "Conectando con el motor externo…"
        } else {
            "Generando respuesta…"
        }

        val task = FutureTask<Void?>({
            // Publica la generación de ESTE turno: la solicitud
            // externa se rechaza si, al llegar a ella, el turno ya
            // fue sustituido, cancelado por STOP o descartado por
            // una limpieza de sesión.
            turnGeneration.set(myGeneration)
            try {
                val turn = try {
                    core.generateReply(trimmed, commitGuard = replyCommitGuard)
                } catch (cancelled: CancellationException) {
                    // Cancelación propagada hasta aquí: el turno se
                    // abandona sin publicarse (sin fallback).
                    null
                } catch (unexpected: Exception) {
                    // Un fallo inesperado jamás rompe la sesión.
                    null
                }
                if (turn != null) {
                    testHookAfterGenerate?.invoke()
                    publishTurn(turn, myGeneration)
                } else {
                    clearWaiting(myGeneration)
                }
            } finally {
                turnGeneration.remove()
            }
            null
        }, null)

        synchronized(lock) {
            pendingReply = task
        }

        try {
            replyExecutor.execute(task)
        } catch (rejected: Exception) {
            // Ejecutor cerrado (ViewModel destruido): sin respuesta.
            synchronized(lock) { pendingReply = null }
        }
    }

    /**
     * Publica el turno en el hilo principal solo si sigue siendo
     * el turno vigente (ningún resultado antiguo sobrescribe la
     * conversación nueva).
     */
    private fun publishTurn(turn: CapriTurn, myGeneration: Long) {
        runOnMain {
            synchronized(turnMonitor) {
                if (myGeneration != generation.get()) {
                    // Turno obsoleto: el registro pendiente se
                    // DESCARTA sin incorporarse jamás al contexto (A″).
                    turn.pendingReplyContext = null
                    return@runOnMain
                }

                // A″: la comprobación de generación, la confirmación
                // del registro y la publicación (estado de la interfaz)
                // ocurren en UNA sola sección crítica sobre el monitor
                // compartido con la invalidación del turno: no existe
                // ventana entre lo registrado y lo publicado. Sin I/O.
                testHookDuringPublish?.invoke()
                core.commitReplyContext(turn)

                isWaiting.value = false

                val published = ChatMessage(
                    author = ChatAuthor.CAPRI,
                    text = turn.replyText,
                    mood = turn.mood,
                    expression = turn.expression,
                    origin = turn.origin
                )
                messages.add(published)

                // Voz (9.9A): SOLO las respuestas reales de Capri se
                // leen en voz alta, con el texto EXACTO publicado. El
                // texto de estado, las notas de sesión y cualquier
                // contenido interno jamás se verbalizan.
                voice.speak(published.text, published.id)

                expression.value = turn.expression
                status.value = composeStatus(turn)
            }
        }
    }

    /**
     * Texto de estado para la interfaz: identifica el motor que
     * respondió y, si el motor externo falló, el motivo genérico.
     * NUNCA contiene mensajes, historiales, tokens, secretos ni
     * datos personales.
     */
    private fun composeStatus(turn: CapriTurn): String {
        val base = "Intención detectada: ${turn.reasoning.intent.name}"
        if (turn.origin == CapriReplyOrigin.AI_ENGINE) {
            return "$base · Motor: GROK"
        }
        if (!externalEngineReady()) {
            return base
        }
        val motivo = when (val outcome = aiClient?.lastOutcome) {
            ExternalOutcome.Timeout -> "sin respuesta a tiempo"
            ExternalOutcome.NetworkError -> "error de conexión"
            is ExternalOutcome.HttpError ->
                "el servidor rechazó la petición (HTTP ${outcome.code})"
            ExternalOutcome.InvalidResponse -> "respuesta no válida del motor"
            ExternalOutcome.Blocked -> "sin autorización externa"
            ExternalOutcome.Cancelled -> "solicitud cancelada"
            else -> "motor externo no disponible"
        }
        return "$base · Motor local · Motivo: $motivo"
    }

    /** Marca el fin de la espera si este turno sigue siendo el vigente. */
    private fun clearWaiting(myGeneration: Long) {
        runOnMain {
            if (myGeneration == generation.get()) {
                isWaiting.value = false
            }
        }
    }

    /**
     * Autoriza el uso del motor externo. Debe llamarse SOLO
     * después de mostrar [com.capri.assistant.ai.EXTERNAL_CONSENT_NOTICE]
     * al usuario. Estado volátil de sesión.
     */
    fun grantExternalConsent() {
        externalConsent.value = true
        aiClient?.grant()
        refreshEngine()
        status.value = if (rawClient != null) {
            "Motor externo autorizado. Motor activo: GROK."
        } else {
            "Motor externo autorizado (sin conexión configurada)."
        }
    }

    /**
     * Revoca el consentimiento externo: impide nuevas solicitudes
     * al motor externo y cancela la que esté en vuelo (su
     * resultado se descarta). La aplicación vuelve al motor local.
     */
    fun revokeExternalConsent() {
        externalConsent.value = false
        aiClient?.revoke()
        supersedePending()
        refreshEngine()
        status.value = "Motor externo revocado. Usando motor local."
    }

    private fun externalEngineReady(): Boolean =
        rawClient != null && externalConsent.value

    private fun refreshEngine() {
        activeEngine.value = if (externalEngineReady()) {
            CapriEngine.GROK
        } else {
            CapriEngine.LOCAL
        }
    }

    /**
     * Cancela la solicitud en vuelo y devuelve el nuevo
     * identificador de generación. Los resultados anteriores
     * quedan invalidados.
     */
    private fun supersedePending(): Long {
        // INVALIDACIÓN DEL TURNO y MARCA DE CANCELACIÓN del cliente
        // en UNA sola sección crítica (el monitor compartido con la
        // precondición de inicio de solicitud y el permiso de
        // escritura): no existe la ventana en la que una solicitud
        // pudiera autorizar su escritura entre ambas. El "kill" del
        // turno ocurre sobre el MISMO monitor que esas decisiones:
        // o la solicitud ya validó su turno (y se cancela en vuelo),
        // o el kill va primero (y la solicitud jamás se inicia).
        var desconexiones: List<() -> Unit> = emptyList()
        val myGeneration = synchronized(turnMonitor) {
            val killed = generation.incrementAndGet()
            val raw = rawClient
            if (raw is CapriHttpClient) {
                desconexiones = raw.markPendingCancels()
            }
            killed
        }
        val previous = synchronized(lock) {
            val current = pendingReply
            pendingReply = null
            current
        }
        previous?.cancel(true)
        // I/O (desconexiones) fuera de todo lock.
        for (disconnect in desconexiones) {
            disconnect()
        }
        isWaiting.value = false
        return myGeneration
    }

    /**
     * STOP: cancela las acciones pendientes sin ejecutar y, si hay
     * una solicitud de respuesta en vuelo, la cancela también (su
     * resultado se descarta).
     */
    fun stopActions() {

        // STOP: la voz se interrumpe INMEDIATAMENTE.
        voice.stop()

        val inFlight = synchronized(lock) {
            pendingReply?.takeIf { !it.isDone } != null
        }
        testHookAfterInFlightCheck?.invoke()
        supersedePending()

        val stopped = core.stopPendingActions()

        status.value = when {
            inFlight && stopped == 0 ->
                "Solicitud en curso cancelada."
            inFlight ->
                "Solicitud en curso cancelada. $stopped acción(es) pendiente(s) cancelada(s)."
            stopped == 0 ->
                "No hay acciones pendientes."
            else ->
                "$stopped acción(es) pendiente(s) cancelada(s)."
        }
    }

    /**
     * Limpia el contexto temporal de la sesión y el historial
     * visible. NO elimina aprendizajes, intereses, experiencias
     * ni propuestas: esos módulos se conservan.
     *
     * Toda solicitud en vuelo se cancela: su resultado no puede
     * colarse en la sesión nueva.
     */
    fun clearSession() {

        voice.stop()
        supersedePending()

        core.clearSessionContext()

        messages.clear()
        expression.value = CapriExpressionState.NORMAL
        status.value = "Contexto de sesión limpiado."

        messages.add(
            ChatMessage(
                author = ChatAuthor.CAPRI,
                text = "Contexto temporal limpiado. " +
                    "Empezamos una sesión nueva.",
                mood = CapriMood.NORMAL,
                expression = CapriExpressionState.NORMAL
            )
        )
    }

    override fun onCleared() {
        supersedePending()
        // Liberación de los recursos TTS (Etapa 9.9A).
        voice.release()
        if (ownsExecutor && replyExecutor is ExecutorService) {
            replyExecutor.shutdownNow()
        }
        super.onCleared()
    }

    /**
     * Construye el cliente real desde la configuración, solo si
     * hay endpoint configurado. Sin endpoint (por defecto), la
     * conexión queda desactivada.
     */
    private fun buildConfiguredClient(): CapriAiClient? {
        // Regla Etapa 9.7: SOLO production con número de proyecto
        // configurado puede construir cliente externo. Dev (y
        // production sin proyecto) quedan en motor local.
        if (!CapriAiConfig.canBuildExternalClient()) return null
        val endpoint = CapriAiConfig.ENDPOINT.trim()
        if (endpoint.isEmpty()) return null
        val integrity = integrityOverride
            ?: appContext?.let {
                PlayIntegrityTokenSource(it, CapriAiConfig.GCP_PROJECT_NUMBER)
            }
            ?: return null
        return CapriHttpClient(
            endpoint = endpoint,
            integrity = integrity
        )
    }

    /**
     * Publica en el hilo principal. En pruebas JVM sin Looper
     * real se ejecuta en el hilo actual.
     */
    private fun runOnMain(block: () -> Unit) {
        val posted = runCatching {
            Handler(Looper.getMainLooper()).post(block)
        }.isSuccess
        if (!posted) {
            block()
        }
    }

    /**
     * DECORADOR DE GENERACIÓN del motor externo. Vive entre
     * [CapriCore] y el gate de consentimiento y comprueba, en el
     * punto inmediatamente anterior a iniciar la solicitud
     * ([CapriAiClient.ask]), que el turno que la solicita sigue
     * siendo el vigente. Un turno obsoleto (STOP, sustitución o
     * limpieza de sesión) termina en [CancellationException] SIN
     * llegar al cliente: ni se transmite nada, ni se publica un
     * resultado antiguo, ni la cancelación se convierte en un
     * fallback que parezca válido.
     *
     * No añade locks: solo lee el contador de generación
     * (atómico) y el ThreadLocal del turno. Las protecciones de
     * consentimiento del coordinador se conservan intactas en el
     * gate decorado.
     */
    private inner class GenerationGuardedClient(
        private val gate: CapriAiClient
    ) : CapriAiClient {
        override fun ask(request: AiRequest): AiResult {
            // Costura de prueba: punto inmediatamente ANTES de
            // validar la generación. La comprobación va DESPUÉS,
            // para que una cancelación durante la costura se
            // detecte (Caso A).
            testHookBeforeExternalRequest?.invoke()

            // Comprobación temprana del turno: fallo rápido. La
            // protección que CIERRA la carrera vive en el inicio
            // real de la solicitud (CapriHttpClient.ask, atómica
            // con la captura del contador de cancelaciones).
            if (!turnIsCurrent()) {
                throw CancellationException("Turno obsoleto: solicitud externa cancelada")
            }

            // Costura de prueba: después de validar y justo antes
            // de entrar al gate (Caso B). Una cancelación aquí debe
            // impedir que la solicitud se inicie.
            testHookBeforeGateEntry?.invoke()

            return gate.ask(request)
        }
    }
}
