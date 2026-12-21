package com.capri.assistant.ai

import com.capri.assistant.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PRUEBAS DE LAS VARIANTES DE COMPILACIÓN (Etapas 9.5, 9.7 y 9.8A).
 *
 * Se ejecutan en CADA variante (testDevDebugUnitTest,
 * testProductionDebugUnitTest y testInternalDebugUnitTest) contra el
 * BuildConfig REAL de esa variante: identificadores, etiquetas y
 * ausencia de credenciales se verifican con los valores de
 * compilación reales, no con supuestos.
 */
class CapriBuildVariantTest {

    // ---------------------------------------------------------------
    // Identificadores y etiquetas de las TRES variantes
    // ---------------------------------------------------------------

    @Test
    fun cadaVarianteDeclaraSuIdentificadorDeAplicacion() {
        val esperado = when (BuildConfig.FLAVOR) {
            "dev" -> "com.capri.assistant.dev"
            "production" -> "com.capri.assistant"
            // internal usa el package ID OFICIAL: el Worker solo
            // verifica `com.capri.assistant` y esta variante existe
            // para probar Play Integrity con el paquete real.
            "internal" -> "com.capri.assistant"
            else -> null
        }
        assertEquals(
            "Flavor inesperada: ${BuildConfig.FLAVOR}",
            esperado,
            BuildConfig.APPLICATION_ID
        )
    }

    @Test
    fun cadaVarianteDeclaraSuEtiquetaDeAplicacion() {
        val esperado = when (BuildConfig.FLAVOR) {
            "dev" -> "CAPRI Dev"
            "production" -> "CAPRI"
            // Identificación visual de la variante de pruebas
            // internas (Etapa 9.8A).
            "internal" -> "CAPRI Test Interno"
            else -> null
        }
        assertEquals(
            "Etiqueta inesperada para ${BuildConfig.FLAVOR}",
            esperado,
            BuildConfig.APP_LABEL
        )
    }

    // ---------------------------------------------------------------
    // Sin credenciales en BuildConfig (ni en el repositorio)
    // ---------------------------------------------------------------

    @Test
    fun ningunaVarianteIncluyeCredenciales() {
        // Sin propiedades locales (el estado del repositorio y de
        // CI): endpoint vacío y proyecto 0 en TODAS las variantes.
        assertEquals("", BuildConfig.CAPRI_ENDPOINT)
        assertEquals(0L, BuildConfig.CAPRI_GCP_PROJECT_NUMBER)
        assertEquals("", CapriAiConfig.ENDPOINT)
        assertEquals(0L, CapriAiConfig.GCP_PROJECT_NUMBER)
    }

    @Test
    fun buildConfigNoContieneClavesTokensNiSecretos() {
        // Ningún campo del BuildConfig real puede llamarse ni
        // contener una credencial. El BuildConfig de cada variante
        // se genera de app/build.gradle.kts: esto verificable desde
        // la compilación real de CI.
        val patronCredencial = Regex("KEY|SECRET|TOKEN|PASSWORD|CREDENTIAL|PRIVATE", RegexOption.IGNORE_CASE)
        val patronValor = Regex("-----BEGIN|AIza[0-9A-Za-z_-]{10,}|sk-[0-9A-Za-z]{10,}|xai-[0-9A-Za-z]{10,}")
        for (campo in BuildConfig::class.java.declaredFields) {
            assertFalse(
                "Campo de BuildConfig con nombre de credencial: ${campo.name}",
                patronCredencial.containsMatchIn(campo.name)
            )
            if (campo.type == String::class.java) {
                val valor = campo.get(null) as? String ?: continue
                assertFalse(
                    "Campo ${campo.name} contiene un valor con forma de credencial",
                    patronValor.containsMatchIn(valor)
                )
            }
        }
    }

    // ---------------------------------------------------------------
    // Regla de conexión externa por variante (Etapas 9.7 y 9.8A)
    // ---------------------------------------------------------------

    @Test
    fun devNuncaConstruyeClienteExterno() {
        // Criterio Android 4: la variante Dev queda EXCLUSIVAMENTE
        // en el motor local, incluso con valores forzados —ni siquiera
        // con un endpoint Dev válido—: la regla es dura.
        assertFalse(CapriAiConfig.canBuildExternalClient(flavor = "dev", projectNumber = 42L))
        assertFalse(CapriAiConfig.canBuildExternalClient(flavor = "dev", projectNumber = 0L))
        assertFalse(
            CapriAiConfig.canBuildExternalClient(
                flavor = "dev",
                projectNumber = 42L,
                endpoint = "https://capri-grok-bridge-dev.cuenta.workers.dev"
            )
        )
    }

    @Test
    fun productionSinNumeroDeProyectoNoConstruyeClienteExterno() {
        // Criterio Android 5: production SIN número de proyecto (0,
        // el estado actual del repositorio) → conexión externa
        // DESACTIVADA. Con proyecto configurado, production puede
        // (regla 9.7 inalterada).
        assertFalse(
            CapriAiConfig.canBuildExternalClient(flavor = "production", projectNumber = 0L)
        )
        assertTrue(
            CapriAiConfig.canBuildExternalClient(flavor = "production", projectNumber = 42L)
        )
    }

    @Test
    fun internalSinPropiedadesLocalesNoConstruyeClienteExterno() {
        // Etapa 9.8A: sin propiedades locales (endpoint vacío y/o
        // proyecto 0), internal queda DESACTIVADA igual que las demás.
        assertFalse(
            CapriAiConfig.canBuildExternalClient(flavor = "internal", projectNumber = 0L, endpoint = "")
        )
        assertFalse(
            CapriAiConfig.canBuildExternalClient(
                flavor = "internal",
                projectNumber = 0L,
                endpoint = "https://capri-grok-bridge-dev.cuenta.workers.dev"
            )
        )
        assertFalse(
            CapriAiConfig.canBuildExternalClient(flavor = "internal", projectNumber = 42L, endpoint = "")
        )
    }

    @Test
    fun internalSoloAceptaConfiguracionDevValida() {
        // Etapa 9.8A: internal solo construye cliente externo con
        // endpoint HTTPS del Worker Dev Y número de proyecto > 0.
        assertTrue(
            CapriAiConfig.canBuildExternalClient(
                flavor = "internal",
                projectNumber = 42L,
                endpoint = "https://capri-grok-bridge-dev.cuenta.workers.dev"
            )
        )
        assertTrue(
            CapriAiConfig.canBuildExternalClient(
                flavor = "internal",
                projectNumber = 42L,
                endpoint = "https://capri-grok-bridge-dev.cuenta.workers.dev/"
            )
        )
    }

    @Test
    fun internalRechazaEndpointHttpVacioODeProduccion() {
        val invalidos = listOf(
            "",                                        // vacío
            "http://capri-grok-bridge-dev.cuenta.workers.dev",  // sin HTTPS
            "ftp://capri-grok-bridge-dev.cuenta.workers.dev",   // esquema desconocido
            "https://capri-grok-bridge-prod.cuenta.workers.dev",// Worker de PRODUCCIÓN
            "https://capri-grok-bridge-prod.cuenta.workers.dev/",// producción (barra final)
            "https://capri.example.com",               // dominio ajeno
            "https://capri-grok-bridge-dev.cuenta.workers.dev?x=1", // con consulta
            "https://user:pass@capri-grok-bridge-dev.cuenta.workers.dev", // credenciales en URL
            "https://capri-grok-bridge-dev.cuenta.workers.dev:8080",     // puerto no estándar
            "capri-grok-bridge-dev.cuenta.workers.dev"  // sin esquema
        )
        for (endpoint in invalidos) {
            assertFalse(
                "Debía rechazar el endpoint: <$endpoint>",
                CapriAiConfig.canBuildExternalClient(
                    flavor = "internal",
                    projectNumber = 42L,
                    endpoint = endpoint
                )
            )
            assertFalse(
                "esEndpointWorkerDev debía rechazar: <$endpoint>",
                CapriAiConfig.esEndpointWorkerDev(endpoint)
            )
        }
    }

    @Test
    fun internalRechazaRutasAdicionalesEnElEndpoint() {
        val endpointDev = "https://capri-grok-bridge-dev.cuenta.workers.dev"
        // Únicamente la ruta vacía o "/" son válidas:
        assertTrue(CapriAiConfig.esEndpointWorkerDev(endpointDev))
        assertTrue(CapriAiConfig.esEndpointWorkerDev("$endpointDev/"))
        val rutasInvalidas = listOf(
            "/ruta-adicional",
            "/ruta-adicional/",
            "/api/v1/chat"
        )
        for (ruta in rutasInvalidas) {
            assertFalse(
                "Debía rechazar la ruta adicional: <$ruta>",
                CapriAiConfig.esEndpointWorkerDev(endpointDev + ruta)
            )
            assertFalse(
                "Debía rechazar la ruta adicional: <$ruta>",
                CapriAiConfig.canBuildExternalClient(
                    flavor = "internal",
                    projectNumber = 42L,
                    endpoint = endpointDev + ruta
                )
            )
        }
    }

    @Test
    fun numeroDeProyectoInvalidoOAusenteDesactivaInternal() {
        val endpointDev = "https://capri-grok-bridge-dev.cuenta.workers.dev"
        assertFalse(
            CapriAiConfig.canBuildExternalClient(flavor = "internal", projectNumber = 0L, endpoint = endpointDev)
        )
        assertFalse(
            CapriAiConfig.canBuildExternalClient(flavor = "internal", projectNumber = -1L, endpoint = endpointDev)
        )
    }

    @Test
    fun laConfiguracionActualDejaLaConexionExternaDesactivada() {
        // Estado REAL de esta compilación (sin propiedades locales:
        // endpoint vacío y proyecto 0 en las tres variantes): nunca
        // cliente externo.
        assertEquals("", BuildConfig.CAPRI_ENDPOINT)
        assertEquals(0L, BuildConfig.CAPRI_GCP_PROJECT_NUMBER)
        assertFalse(CapriAiConfig.canBuildExternalClient())
    }

    @Test
    fun versionCodeYVersionNameDelBundle() {
        // Etapa 9.8B: versionado único por paquete (compartido con
        // el futuro producción). El bundle internalRelease usa 3.
        assertEquals(3L, BuildConfig.VERSION_CODE.toLong())
        assertEquals("2.0-9.8b", BuildConfig.VERSION_NAME)
    }
}
