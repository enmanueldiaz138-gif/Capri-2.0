package com.capri.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PRUEBAS DE PLAY INTEGRITY — PROVEEDOR (Etapa 9.7, Corrección 2).
 *
 * Inicialización DIFERIDA de la cadena de integridad y captura de
 * errores de inicialización y de preparación del proveedor: si
 * Google Play Services no está disponible, todo falla en silencio
 * (token `null`, sin excepción) y CAPRI continúa con el motor local.
 * Dependencias simuladas inyectadas (sin Play Services real): los
 * fakes implementan NUESTRA interfaz, nunca los tipos de Google.
 */
class PlayIntegrityTokenSourceTest {

    /** Cadena simulada: registra el hash y decide el token. */
    private class CadenaFake(
        private val alSolicitar: (String) -> String?
    ) : CapriIntegrityTokenSource {
        var ultimoHash: String? = null
            private set
        var solicitudes: Int = 0
            private set

        override fun tokenFor(requestHash: String): String? {
            solicitudes += 1
            ultimoHash = requestHash
            return alSolicitar(requestHash)
        }
    }

    @Test
    fun laInicializacionEsDiferidaHastaElPrimerUso() {
        var creaciones = 0
        val source = PlayIntegrityTokenSource({
            creaciones += 1
            throw IllegalStateException("no debe llegarse en el constructor")
        })

        // Construir NO toca Play Services (inicialización diferida).
        assertEquals(0, creaciones)

        // El primer uso intenta crear la cadena (y captura el fallo).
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
        val source = PlayIntegrityTokenSource({
            throw IllegalStateException("Play Services no disponible")
        })
        assertNull(source.tokenFor("hash-cualquiera"))
    }

    @Test
    fun cadenaNulaDevuelveNullSinLanzar() {
        val source = PlayIntegrityTokenSource({ null })
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun falloAlPrepararElProveedorDevuelveNull() {
        // La preparación del proveedor falla en silencio.
        val cadena = CadenaFake { throw IllegalStateException("preparación fallida") }
        val source = PlayIntegrityTokenSource({ cadena })
        assertNull(source.tokenFor("hash"))
    }

    @Test
    fun tokenNuloOEnBlancoSeTomaComoFallo() {
        val nula = CadenaFake { null }
        assertNull(PlayIntegrityTokenSource({ nula }).tokenFor("hash"))

        val enBlanco = CadenaFake { "   " }
        assertNull(PlayIntegrityTokenSource({ enBlanco }).tokenFor("hash"))
    }

    @Test
    fun tokenValidoSeDevuelveYElHashSeComprometeExacto() {
        val cadena = CadenaFake { "token-simulado" }
        val source = PlayIntegrityTokenSource({ cadena })

        assertEquals("token-simulado", source.tokenFor("hash-exacto"))
        assertEquals(1, cadena.solicitudes)
        assertEquals("hash-exacto", cadena.ultimoHash)
    }

    @Test
    fun sinTokenValidoNoHayNadaQueTransmitir() {
        // Contrato de la fuente: null = NO transmitir. Con la cadena
        // rota (Play Services ausente) nunca hay token.
        val rota = PlayIntegrityTokenSource({
            throw IllegalStateException("Play Services no disponible")
        })
        for (vez in 1..3) {
            assertNull(rota.tokenFor("hash-$vez"))
        }
    }
}
