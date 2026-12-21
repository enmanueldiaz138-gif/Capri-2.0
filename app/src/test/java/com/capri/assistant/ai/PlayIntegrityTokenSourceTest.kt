package com.capri.assistant.ai

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.StandardIntegrityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PRUEBAS DE PLAY INTEGRITY — PROVEEDOR (Etapa 9.7, Corrección 2).
 *
 * Inicialización DIFERIDA de `StandardIntegrityManager` y captura
 * de errores de inicialización y de preparación del proveedor: si
 * Google Play Services no está disponible, todo falla en silencio
 * (token `null`) y CAPRI continúa con el motor local. Dependencias
 * simuladas inyectadas (sin Play Services real).
 */
class PlayIntegrityTokenSourceTest {

    private class ManagerFake(
        private val alPreparar: () -> Task<StandardIntegrityManager.StandardIntegrityTokenProvider>
    ) : StandardIntegrityManager {
        override fun prepareIntegrityToken(
            request: StandardIntegrityManager.PrepareIntegrityTokenRequest
        ): Task<StandardIntegrityManager.StandardIntegrityTokenProvider> = alPreparar()
    }

    private class ProveedorFake(
        private val alSolicitar: (StandardIntegrityManager.StandardIntegrityTokenRequest) -> Task<StandardIntegrityManager.StandardIntegrityToken>
    ) : StandardIntegrityManager.StandardIntegrityTokenProvider {
        var ultimoRequest: StandardIntegrityManager.StandardIntegrityTokenRequest? = null
            private set
        override fun request(
            request: StandardIntegrityManager.StandardIntegrityTokenRequest
        ): Task<StandardIntegrityManager.StandardIntegrityToken> {
            ultimoRequest = request
            return alSolicitar(request)
        }
    }

    private class TokenFake(private val valor: String) :
        StandardIntegrityManager.StandardIntegrityToken {
        override fun token(): String = valor
    }

    @Test
    fun laInicializacionEsDiferidaHastaElPrimerUso() {
        var creaciones = 0
        val source = PlayIntegrityTokenSource(42L) {
            creaciones += 1
            throw IllegalStateException("no debe llegarse en el constructor")
        }

        // Construir NO toca Play Services (inicialización diferida).
        assertEquals(0, creaciones)

        // El primer uso intenta crear el manager (y captura el fallo).
        assertNull(source.tokenFor("hash"))
        assertEquals(1, creaciones)

        // Los usos siguientes reutilizan lo ya resuelto (en memoria).
        assertNull(source.tokenFor("hash"))
        assertEquals(1, creaciones)
    }

    @Test
    fun falloDeInicializacionNoLanzaYDevuelveNull() {
        // Google Play Services ausente o roto: excepción capturada,
        // jamás propagada, y sin token (no hay transmisión).
        val source = PlayIntegrityTokenSource(42L) {
            throw IllegalStateException("Play Services no disponible")
        }
        assertNull(source.tokenFor("hash-cualquiera"))
    }

    @Test
    fun factoryNuloDevuelveNullSinLanzar() {
        val source = PlayIntegrityTokenSource(42L) { null }
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun falloAlPrepararElProveedorDevuelveNull() {
        val source = PlayIntegrityTokenSource(42L) {
            ManagerFake { throw IllegalStateException("preparación fallida") }
        }
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun falloDeTareaAlPrepararElProveedorDevuelveNull() {
        val source = PlayIntegrityTokenSource(42L) {
            ManagerFake {
                Tasks.forException(
                    IllegalStateException("sin proveedor")
                )
            }
        }
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun falloAlSolicitarElTokenDevuelveNull() {
        val proveedor = ProveedorFake {
            throw IllegalStateException("solicitud de token fallida")
        }
        val source = PlayIntegrityTokenSource(42L) {
            ManagerFake { Tasks.forResult(proveedor) }
        }
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun tokenEnBlancoSeTomaComoFallo() {
        val proveedor = ProveedorFake { Tasks.forResult(TokenFake("   ")) }
        val source = PlayIntegrityTokenSource(42L) {
            ManagerFake { Tasks.forResult(proveedor) }
        }
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun tokenValidoSeDevuelveYElHashSeComprometeExacto() {
        val proveedor = ProveedorFake {
            Tasks.forResult(TokenFake("token-simulado"))
        }
        val source = PlayIntegrityTokenSource(42L) {
            ManagerFake { Tasks.forResult(proveedor) }
        }

        assertEquals("token-simulado", source.tokenFor("hash-exacto"))
        assertNotNull(proveedor.ultimoRequest)
        assertEquals("hash-exacto", proveedor.ultimoRequest!!.requestHash())
    }
}
