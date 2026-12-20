package com.capri.assistant.ai

import com.capri.assistant.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * PRUEBAS DE LAS VARIANTES DE COMPILACIÓN (Etapa 9.5).
 *
 * Se ejecutan en CADA variante (testDevDebugUnitTest y
 * testProductionDebugUnitTest) contra el BuildConfig REAL de esa
 * variante: identificadores y ausencia de credenciales se verifican
 * con los valores de compilación reales, no con supuestos.
 */
class CapriBuildVariantTest {

    @Test
    fun cadaVarianteDeclaraSuIdentificadorDeAplicacion() {
        val esperado = when (BuildConfig.FLAVOR) {
            "dev" -> "com.capri.assistant.dev"
            "production" -> "com.capri.assistant"
            else -> null
        }
        assertEquals(
            "Flavor inesperada: ${BuildConfig.FLAVOR}",
            esperado,
            BuildConfig.APPLICATION_ID
        )
    }

    @Test
    fun ningunaVarianteIncluyeCredenciales() {
        assertEquals("", BuildConfig.CAPRI_ENDPOINT)
        assertEquals("", BuildConfig.CAPRI_APP_TOKEN)
        assertEquals("", CapriAiConfig.ENDPOINT)
        assertEquals("", CapriAiConfig.APP_TOKEN)
    }
}
