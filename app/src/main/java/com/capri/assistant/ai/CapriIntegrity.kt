package com.capri.assistant.ai

import android.content.Context
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * PLAY INTEGRITY — FUENTE DE TOKENS (Etapa 9.7).
 *
 * La app solicita un token Standard Integrity por solicitud, con el
 * hash SHA-256 del cuerpo JSON EXACTO que se enviará al Worker. El
 * Worker verifica el token contra Google: sin verificación válida no
 * se acepta nada. APP_TOKEN/X-Capri-Token quedaron ELIMINADOS.
 *
 * PRIVACIDAD Y SEGURIDAD:
 *  - El APK no contiene claves privadas ni credenciales de Google.
 *  - El proveedor preparado se conserva SOLO en memoria durante la
 *    sesión (sin almacenamiento persistente).
 *  - Cualquier fallo devuelve null y la solicitud NO se transmite
 *    (la app sigue con el motor local, LOCAL_ENGINE).
 */

/**
 * Fuente de tokens de integridad. Inyectable para pruebas
 * (dependencias simuladas inyectadas).
 */
interface CapriIntegrityTokenSource {
    /**
     * Token Standard Integrity comprometido con [requestHash],
     * o `null` si el proveedor falla (no transmitir la solicitud).
     */
    fun tokenFor(requestHash: String): String?
}

/**
 * Utilidades de hash para Play Integrity.
 */
object CapriIntegrity {

    /**
     * SHA-256 del cuerpo JSON EXACTO que se enviará, codificado en
     * Base64 URL-safe sin padding (forma del `requestHash` de Play
     * Integrity). Reproducible: mismo cuerpo → mismo hash.
     */
    fun requestHashOf(body: String): String = requestHashOf(body.toByteArray(Charsets.UTF_8))

    /** Hash del cuerpo en bytes EXACTOS que se transmitirán. */
    fun requestHashOf(payload: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(payload)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}

// ─── Orquestación de la recuperación del proveedor ─────────────────
// Zona con TIPOS PROPIOS: toda la lógica de recuperación vive aquí y
// se prueba sin tocar los tipos de Google (que solo se invocan desde
// PlayIntegrityChain, ver abajo).

/**
 * Resultado de un intento de solicitud de token:
 *  - [Ok]: token obtenido;
 *  - [ProveedorInvalido]: Google indicó que el proveedor preparado ya
 *    no sirve (expiró). [identidad] asocia el fallo con el proveedor
 *    EXACTO que lo produjo (identidad opaca de la implementación
 *    real), de modo que solo ese proveedor puede descartarse y un
 *    fallo tardío de una generación anterior jamás afecta al
 *    proveedor vigente;
 *  - [Error]: cualquier otro fallo (red, tiempo de espera, veredicto
 *    vacío…): NO procede recuperación ni reintentos.
 */
internal sealed class IntentoToken {
    data class Ok(val token: String) : IntentoToken()
    data class ProveedorInvalido(val identidad: Any) : IntentoToken()
    object Error : IntentoToken()
}

/**
 * Operaciones del proveedor de tokens de Play Integrity, con
 * semántica de recuperación explícita. La implementación real está
 * en [PlayIntegrityChain] (zona de tipos de Google).
 */
internal interface OperacionesProveedor {
    /** Garantiza un proveedor preparado; `false` si no fue posible. */
    fun preparar(): Boolean

    /**
     * Descarta el proveedor [identidad] que produjo un fallo
     * [IntentoToken.ProveedorInvalido], SOLO si todavía es el
     * proveedor vigente.
     *
     * @return `true` si ESTE llamador lo descartó (debe preparar un
     * proveedor nuevo); `false` si ya no es el vigente — otro hilo lo
     * reemplazó, o el fallo llega tarde de una generación anterior —
     * y el proveedor actual no debe tocarse (ni prepararse de más).
     */
    fun descartar(identidad: Any): Boolean

    /** Pide el token y clasifica el resultado en [IntentoToken]. */
    fun pedirToken(requestHash: String): IntentoToken
}

/**
 * Recuperación CONTROLADA del proveedor expirado o inválido.
 *
 * Flujo cuando Google indica que el proveedor es inválido
 * ([IntentoToken.ProveedorInvalido]): descartar el proveedor
 * anterior, preparar uno nuevo y reintentar la solicitud del token
 * UNA sola vez. Si la recuperación falla —o el reintento también
 * falla— se devuelve `null` y la app continúa con el motor local
 * (LOCAL_ENGINE). Nunca hay reintentos ilimitados: los errores
 * generales de red o desconocidos ([IntentoToken.Error]) no
 * disparan recuperación alguna.
 */
internal class RecuperacionProveedor(
    private val ops: OperacionesProveedor
) : CapriIntegrityTokenSource {

    override fun tokenFor(requestHash: String): String? {
        return try {
            when (val intento = ops.pedirToken(requestHash)) {
                is IntentoToken.Ok -> intento.token
                is IntentoToken.ProveedorInvalido ->
                    recuperarYReintentar(requestHash, intento.identidad)
                IntentoToken.Error -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Descarta → prepara → reintenta (una sola vez). Cada
     * recuperación porta la identidad del proveedor que falló: un
     * fallo tardío de una generación anterior no puede retirar ni
     * sustituir a un proveedor nuevo. La sección se serializa para
     * que solicitudes concurrentes no provoquen preparaciones
     * innecesarias; si otro hilo ya reemplazó el proveedor, se
     * reintenta con el proveedor vigente sin preparar de más.
     */
    private fun recuperarYReintentar(requestHash: String, identidadFallida: Any): String? {
        synchronized(this) {
            if (ops.descartar(identidadFallida) && !ops.preparar()) {
                // Recuperación fallida: sin proveedor nuevo no hay
                // reintento. Fail-closed → null → LOCAL_ENGINE.
                return null
            }
            val reintento = ops.pedirToken(requestHash)
            return (reintento as? IntentoToken.Ok)?.token
        }
    }
}

// ─── Zona de tipos de Google (solo se INVOCAN, nunca se implementan) ─

/**
 * Cadena REAL de Play Integrity (`StandardIntegrityManager`).
 *
 * Los tipos de Google solo se INVOCAN desde aquí (nunca se
 * implementan ni se exponen), y TODOS los errores — creación del
 * manager (p. ej. Google Play Services ausente o roto), preparación
 * del proveedor o solicitud del token — se capturan y se clasifican:
 * jamás se lanzan hacia el llamador.
 *
 * PROVEEDOR EXPIRADO: cuando Google indica que el proveedor
 * preparado ya no es válido (`INTEGRITY_TOKEN_PROVIDER_INVALID`),
 * [pedirToken] asocia el fallo con la IDENTIDAD del proveedor que
 * lo produjo y [descartar] retira únicamente esa instancia, y solo
 * si sigue siendo la vigente: un fallo tardío de una generación
 * anterior jamás puede sobrescribir ni retirar a un proveedor nuevo.
 * Con eso [preparar] instala un proveedor nuevo sin preparaciones
 * duplicadas aunque haya solicitudes concurrentes.
 */
internal class PlayIntegrityChain(
    private val appContext: Context,
    private val projectNumber: Long
) : OperacionesProveedor {

    /** DIFERIDO y tolerante a fallos: null si Play Services falla. */
    private val manager: StandardIntegrityManager? by lazy {
        try {
            IntegrityManagerFactory.createStandard(appContext)
        } catch (_: Exception) {
            null
        }
    }

    /** Proveedor preparado, SOLO en memoria (volátil de sesión). */
    @Volatile
    private var provider: StandardIntegrityManager.StandardIntegrityTokenProvider? = null

    private val candado = Any()

    override fun preparar(): Boolean {
        provider?.let { return true }
        synchronized(candado) {
            // Deduplicación: un proveedor ya preparado por otro hilo
            // se reutiliza; solo se prepara uno nuevo si no hay.
            provider?.let { return true }
            val managerLocal = manager ?: return false
            return try {
                val request = StandardIntegrityManager.PrepareIntegrityTokenRequest.builder()
                    .setCloudProjectNumber(projectNumber)
                    .build()
                val preparado = Tasks.await(
                    managerLocal.prepareIntegrityToken(request),
                    PREPARE_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
                provider = preparado
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun descartar(identidad: Any): Boolean {
        synchronized(candado) {
            // Solo retira el proveedor EXACTO que produjo el fallo,
            // y solo si aún es el vigente. Un fallo tardío de una
            // generación anterior (identidad != vigente) no toca
            // nada: nunca se descarta un proveedor nuevo por un
            // fallo antiguo.
            if (provider != null && provider === identidad) {
                provider = null
                return true
            }
            return false
        }
    }

    override fun pedirToken(requestHash: String): IntentoToken {
        if (!preparar()) return IntentoToken.Error
        val usado = provider ?: return IntentoToken.Error
        return try {
            val request = StandardIntegrityManager.StandardIntegrityTokenRequest.builder()
                .setRequestHash(requestHash)
                .build()
            val response = Tasks.await(
                usado.request(request),
                TOKEN_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
            val token = response.token()
            if (token.isNullOrBlank()) IntentoToken.Error else IntentoToken.Ok(token)
        } catch (e: Exception) {
            if (esProveedorInvalido(e)) {
                // El fallo viaja asociado a la identidad del
                // proveedor que lo produjo (nunca a un campo
                // compartido sobrescribible).
                IntentoToken.ProveedorInvalido(usado)
            } else {
                IntentoToken.Error
            }
        }
    }

    /**
     * ¿Google indicó que el proveedor preparado ya no es válido?
     *
     * Detecta `ApiException` con el código
     * `StandardIntegrityErrorCode.INTEGRITY_TOKEN_PROVIDER_INVALID`
     * (incluido `IntegrityServiceException`, que la extiende),
     * recorriendo la cadena de causas porque `Tasks.await` puede
     * envolver el error. Cualquier otro error se clasifica como
     * error general (sin recuperación).
     */
    private fun esProveedorInvalido(error: Throwable): Boolean {
        var actual: Throwable? = error
        var profundidad = 0
        while (actual != null && profundidad < MAX_PROFUNDIDAD_CAUSA) {
            if (actual is ApiException &&
                actual.statusCode == StandardIntegrityErrorCode.INTEGRITY_TOKEN_PROVIDER_INVALID
            ) {
                return true
            }
            actual = actual.cause
            profundidad++
        }
        return false
    }

    private companion object {
        const val PREPARE_TIMEOUT_SECONDS = 10L
        const val TOKEN_TIMEOUT_SECONDS = 10L
        const val MAX_PROFUNDIDAD_CAUSA = 5
    }
}

/**
 * Proveedor de tokens de Play Integrity de la app.
 *
 * INICIALIZACIÓN DIFERIDA: la cadena real NO se crea hasta la
 * primera solicitud de token. TODOS los fallos —de inicialización,
 * de preparación del proveedor o de solicitud— se capturan aquí y
 * devuelven `null` sin excepción hacia el llamador. Sin token
 * válido la solicitud NO se transmite y CAPRI continúa
 * funcionando con el motor local (LOCAL_ENGINE).
 *
 * La cadena incluye la recuperación controlada del proveedor
 * expirado ([RecuperacionProveedor]): UN reintento tras preparar un
 * proveedor nuevo; sin reintentos ilimitados.
 */
class PlayIntegrityTokenSource internal constructor(
    /** Crea la cadena de tokens (inyección para pruebas). */
    private val chainFactory: () -> CapriIntegrityTokenSource?
) : CapriIntegrityTokenSource {

    constructor(appContext: Context, projectNumber: Long) : this(
        { RecuperacionProveedor(PlayIntegrityChain(appContext, projectNumber)) }
    )

    /** DIFERIDO: nada se toca hasta el primer uso; null si falla. */
    private val chain: CapriIntegrityTokenSource? by lazy {
        try {
            chainFactory()
        } catch (_: Exception) {
            null
        }
    }

    override fun tokenFor(requestHash: String): String? {
        val actual = chain ?: return null
        return try {
            // Contrato: token ausente o en blanco = fallo (no
            // transmitir). Se refuerza aquí, además de en la cadena.
            actual.tokenFor(requestHash)?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
