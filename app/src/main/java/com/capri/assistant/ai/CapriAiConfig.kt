package com.capri.assistant.ai

import com.capri.assistant.BuildConfig

/**
 * CONFIGURACIÓN DE LA CONEXIÓN AL MOTOR EXTERNO (Etapa 4).
 *
 * La conexión está DESACTIVADA por defecto: con [ENDPOINT] vacío
 * no se construye ningún [CapriHttpClient] y todo se genera con el
 * motor local. No se usa ninguna URL funcional inventada; para
 * habilitar la conexión hay que sustituir [ENDPOINT] por la URL
 * real del Worker desplegado (ver [CapriHttpClient.PLACEHOLDER_ENDPOINT]
 * como forma de referencia, que NO es funcional).
 *
 * [GCP_PROJECT_NUMBER] es el número de proyecto de Google Cloud
 * para Play Integrity (propiedad PÚBLICA de compilación; `0` = sin
 * configurar y conexión desactivada). La autenticación es la
 * verificación de Play Integrity del Worker (Etapa 9.7):
 * APP_TOKEN/X-Capri-Token fueron ELIMINADOS y ningún secreto viaja
 * en el repositorio ni en el APK.
 *
 * FLUJO DE DATOS — QUÉ SALE DEL DISPOSITIVO Y QUÉ LLEGA AL
 * PROVEEDOR EXTERNO (documentación obligatoria antes de
 * habilitar solicitudes reales):
 *
 * 1. Sale del dispositivo (HTTPS hacia el Cloudflare Worker):
 *    - `message`: el mensaje actual del usuario.
 *    - `history`: hasta MAX_HISTORY_TURNS turnos del diálogo de la
 *      sesión actual (volátil, truncados a MAX_TURN_LENGTH).
 *    - `context`: SOLO el contexto operativo seguro (identidad,
 *      principios, rasgos, estilo, límites e intención/expresión).
 *      Los datos personales (intereses, experiencias,
 *      aprendizajes) NO salen del dispositivo: el consentimiento
 *      de aprendizaje local no habilita su envío, y la
 *      autorización externa explícita queda para una etapa
 *      posterior (CapriCore.buildPersonalContext).
 *    - Cabecera `X-Capri-Integrity-Token` con el token Standard
 *      Integrity comprometido con el hash SHA-256 del cuerpo exacto
 *      ([CapriIntegrity]); sin token no se transmite nada.
 * 2. El Worker filtra el contexto (filterContext): con
 *    ALLOW_PERSONAL_CONTEXT=false (valor por defecto, no se
 *    modifica) descarta TODA sección personal y todo lo posterior
 *    a la primera de ellas, por lo que esas secciones nunca
 *    llegan al modelo.
 * 3. Llega al proveedor externo (xAI/Grok): solo el mensaje, el
 *    diálogo reciente y las secciones SEGURAS del contexto
 *    (identidad, principios, rasgos, estilo, límites e
 *    intención/expresión). Nunca claves, tokens, secretos ni
 *    datos personales: el filtro del Worker queda como defensa
 *    adicional, pero la app ya ni siquiera envía las secciones
 *    personales.
 *
 * Sin memoria permanente: nada de esto se almacena en la app más
 * allá de la sesión volátil actual.
 */
object CapriAiConfig {

    /**
     * URL del Worker. VACÍO = conexión desactivada (por defecto).
     * El valor lo inyecta cada variante de compilación
     * (`buildConfigField` CAPRI_ENDPOINT en app/build.gradle.kts).
     * En el repositorio permanece siempre vacío: ninguna variante
     * activa la conexión real (Etapa 9.5). Para habilitarla haría
     * falta la URL real del Worker desplegado, verificado antes.
     */
    val ENDPOINT: String = BuildConfig.CAPRI_ENDPOINT

    /**
     * Número de proyecto de Google Cloud para Play Integrity
     * (Etapa 9.7). PROPIEDAD PÚBLICA de compilación (no es un
     * secreto). `0` = SIN CONFIGURAR: mientras sea 0, la conexión
     * externa queda DESACTIVADA. El valor lo inyecta cada variante
     * (`buildConfigField` CAPRI_GCP_PROJECT_NUMBER); sigue sin
     * configurarse ninguno. APP_TOKEN fue ELIMINADO: la
     * autenticación es Play Integrity (cabecera
     * `X-Capri-Integrity-Token`, verificada por el Worker contra
     * Google).
     */
    val GCP_PROJECT_NUMBER: Long = BuildConfig.CAPRI_GCP_PROJECT_NUMBER

    /**
     * Regla de separación de entornos (Etapas 9.7 y 9.8A):
     *
     *  - `dev` queda EXCLUSIVAMENTE en el motor local, sin acceso a
     *    ningún Worker, nunca;
     *  - `production` conserva su regla de la Etapa 9.7: solo con
     *    número de proyecto configurado (> 0). Sus valores por
     *    defecto siguen siendo endpoint vacío y proyecto 0
     *    (conexión desactivada);
     *  - `internal` (pruebas internas de Play, Etapa 9.8A) solo
     *    puede construir el cliente externo con endpoint HTTPS del
     *    entorno DEV [esEndpointWorkerDev] y proyecto > 0. Un
     *    endpoint de producción —por configuración accidental— no
     *    supera la validación: nunca se apunta a producción.
     *
     * Función pura y explicable: los parámetros permiten probar la
     * regla con valores arbitrarios.
     */
    fun canBuildExternalClient(
        flavor: String = BuildConfig.FLAVOR,
        projectNumber: Long = GCP_PROJECT_NUMBER,
        endpoint: String = ENDPOINT
    ): Boolean = when (flavor) {
        "production" -> projectNumber > 0L
        "internal" -> projectNumber > 0L && esEndpointWorkerDev(endpoint)
        else -> false // dev (y cualquier otra): solo motor local
    }

    /**
     * ¿[endpoint] pertenece al entorno DEV?
     *
     * Solo se acepta la forma HTTPS del Worker Dev desplegado con
     * `wrangler.dev.toml` (`name = "capri-grok-bridge-dev"`), es
     * decir `https://capri-grok-bridge-dev.<subdominio>.workers.dev`
     * (con o sin barra final, y sin ninguna ruta adicional). Cualquier
     * otra cosa se rechaza: vacío, `http://`, esquemas desconocidos,
     * credenciales en la URL, puertos no estándar, rutas adicionales
     * (solo se admite la ruta vacía o `/`), el Worker de producción
     * (`capri-grok-bridge-prod`) y dominios ajenos a `workers.dev`.
     * Así `internal` jamás puede apuntar a producción por una
     * configuración local accidental.
     */
    fun esEndpointWorkerDev(endpoint: String): Boolean {
        val uri = try {
            java.net.URI(endpoint.trim())
        } catch (_: Exception) {
            return false
        }
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase() ?: return false
        if (!HOST_WORKER_DEV.matches(host)) return false
        // Sin consulta ni fragmento: la URL es solo el origen.
        if (uri.query != null || uri.fragment != null) return false
        // Ruta estricta: únicamente vacía o "/". Cualquier ruta
        // adicional invalida el endpoint.
        val ruta = uri.rawPath ?: ""
        return ruta.isEmpty() || ruta == "/"
    }

    /** Forma exacta del Worker Dev en `*.workers.dev` (Cloudflare). */
    private val HOST_WORKER_DEV =
        Regex("^capri-grok-bridge-dev\\.[a-z0-9-]+\\.workers\\.dev$")
}
