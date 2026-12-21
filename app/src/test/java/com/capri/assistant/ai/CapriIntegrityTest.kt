package com.capri.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * PRUEBAS DE PLAY INTEGRITY — HASH DEL CUERPO (Etapa 9.7).
 *
 * Criterio de aceptación Android 1: el hash del cuerpo puede
 * reproducirse a partir del cuerpo EXACTO que se envía (SHA-256 en
 * Base64 URL-safe sin padding) y es determinista.
 */
class CapriIntegrityTest {

    @Test
    fun hashEsReproducibleDelCuerpoExacto() {
        val cuerpo = "{\"message\":\"hola\",\"history\":[],\"context\":\"\"}"
        val h1 = CapriIntegrity.requestHashOf(cuerpo)
        val h2 = CapriIntegrity.requestHashOf(cuerpo)
        assertEquals(h1, h2)

        // La variante de bytes sobre los bytes EXACTOS coincide.
        assertEquals(h1, CapriIntegrity.requestHashOf(cuerpo.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun hashUsaBase64UrlSafeSinPadding() {
        val hash = CapriIntegrity.requestHashOf("abc")
        // SHA-256("abc") en Base64 URL-safe sin padding (vector conocido).
        assertEquals("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0", hash)
        assertFalse(hash.contains("="))
        assertFalse(hash.contains("+"))
        assertFalse(hash.contains("/"))
    }

    @Test
    fun cuerposDistintosProducenHashDistintos() {
        assertNotEquals(
            CapriIntegrity.requestHashOf("{\"message\":\"a\"}"),
            CapriIntegrity.requestHashOf("{\"message\":\"b\"}")
        )
        // Ni un solo byte de diferencia cambia el hash.
        assertNotEquals(
            CapriIntegrity.requestHashOf("{\"message\":\"a\"}"),
            CapriIntegrity.requestHashOf("{\"message\":\"a\" }")
        )
    }
}
