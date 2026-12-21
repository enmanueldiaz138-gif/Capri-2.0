package com.capri.assistant.ai

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager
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

/**
 * Cadena REAL de Play Integrity (`StandardIntegrityManager`).
 *
 * Los tipos de Google solo se INVOCAN desde aquí (nunca se
 * implementan ni se exponen), y TODOS los errores — creación del
 * manager (p. ej. Google Play Services ausente o roto),
 * preparación del proveedor o solicitud del token — se capturan y
 * devuelven `null`: jamás se lanzan hacia el llamador.
 */
internal class PlayIntegrityChain(
    private val appContext: Context,
    private val projectNumber: Long
) : CapriIntegrityTokenSource {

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

    override fun tokenFor(requestHash: String): String? {
        return try {
            val prepared = prepare() ?: return null
            val request = StandardIntegrityManager.StandardIntegrityTokenRequest.builder()
                .setRequestHash(requestHash)
                .build()
            val response = Tasks.await(
                prepared.request(request),
                TOKEN_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
            response.token().takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun prepare(): StandardIntegrityManager.StandardIntegrityTokenProvider? {
        provider?.let { return it }
        val managerLocal = manager ?: return null
        return try {
            val request = StandardIntegrityManager.PrepareIntegrityTokenRequest.builder()
                .setCloudProjectNumber(projectNumber)
                .build()
            val prepared = Tasks.await(
                managerLocal.prepareIntegrityToken(request),
                PREPARE_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
            provider = prepared
            prepared
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val PREPARE_TIMEOUT_SECONDS = 10L
        const val TOKEN_TIMEOUT_SECONDS = 10L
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
 */
class PlayIntegrityTokenSource internal constructor(
    /** Crea la cadena de tokens (inyección para pruebas). */
    private val chainFactory: () -> CapriIntegrityTokenSource?
) : CapriIntegrityTokenSource {

    constructor(appContext: Context, projectNumber: Long) : this(
        { PlayIntegrityChain(appContext, projectNumber) }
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
