package com.capri.assistant.ai

import com.capri.assistant.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        assertEquals(0L, BuildConfig.CAPRI_GCP_PROJECT_NUMBER)
        assertEquals("", CapriAiConfig.ENDPOINT)
        assertEquals(0L, CapriAiConfig.GCP_PROJECT_NUMBER)
    }

    // ---------------------------------------------------------------
    // Regla Dev/Production de la conexión externa (Etapa 9.7)
    // ---------------------------------------------------------------

    @Test
    fun devNuncaConstruyeClienteExterno() {
        // Criterio Android 4: la variante Dev queda EXCLUSIVAMENTE
        // en el motor local, incluso con valores forzados: la regla
        // es dura, no depende de la configuración.
        assertFalse(CapriAiConfig.canBuildExternalClient(flavor = "dev", projectNumber = 42L))
        assertFalse(CapriAiConfig.canBuildExternalClient(flavor = "dev", projectNumber = 0L))
    }

    @Test
    fun productionSinNumeroDeProyectoNoConstruyeClienteExterno() {
        // Criterio Android 5: production SIN número de proyecto (0,
        // el estado actual del repositorio) → conexión externa
        // DESACTIVADA. Con proyecto configurado, production puede.
        assertFalse(
            CapriAiConfig.canBuildExternalClient(flavor = "production", projectNumber = 0L)
        )
        assertTrue(
            CapriAiConfig.canBuildExternalClient(flavor = "production", projectNumber = 42L)
        )
    }

    @Test
    fun laConfiguracionActualDejaLaConexionExternaDesactivada() {
        // Estado REAL de esta compilación (ambas variantes, sin
        // proyecto ni endpoint): nunca cliente externo.
        assertFalse(CapriAiConfig.canBuildExternalClient())
    }
}
