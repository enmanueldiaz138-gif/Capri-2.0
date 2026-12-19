package com.capri.assistant.ai

import java.util.concurrent.CancellationException

/**
 * COORDINADOR COMPARTIDO consentimiento/transmisión (Etapa 5).
 *
 * Punto de sincronización ÚNICO entre el consentimiento externo
 * ([ConsentGatedClient]) y la capa de transmisión ([CapriHttpClient]).
 * Su [monitor] serializa TODOS los cambios de estado implicados:
 *
 *  - el cambio efectivo del consentimiento (conceder/revocar),
 *  - la marca de "solicitud iniciada" (boletos por llamada),
 *  - el permiso de inicio de escritura (ARMED→AUTHORIZED),
 *  - las marcas de cancelación (cancelled, contador, ARMED→ABORTED),
 *  - el registro de llamadas en vuelo.
 *
 * Con un ÚNICO monitor, el cambio de consentimiento y la autorización
 * de inicio de escritura son MUTUAMENTE EXCLUYENTES y queda un orden
 * inequívoco:
 *
 *  - CASO A — gana la revocación: el estado queda revocado y toda
 *    autorización posterior se RECHAZA aunque la cancelación del
 *    cliente aún no se haya completado; el cuerpo jamás se escribe y
 *    la llamada termina en [CancellationException].
 *  - CASO B — gana la autorización: la escritura obtiene el permiso
 *    primero y la revocación posterior cancela la petición en curso
 *    por el mecanismo existente (marcas + disconnect); el ViewModel
 *    descarta cualquier resultado obsoleto por su protección de
 *    generación.
 *
 * BOLETOS POR SOLICITUD: cada solicitud conserva el epoch que autorizó
 * su inicio ([markTransmission] lo devuelve). Una revocación incrementa
 * el epoch de forma irreversible; una concesión posterior habilita
 * solicitudes NUEVAS pero jamás rehabilita las antiguas — la
 * autorización de escritura exige [keepsOriginalConsent].
 *
 * No existen dos locks independientes: no hay orden de adquisición que
 * invertir entre componentes ni deadlock posible. NUNCA se realiza I/O
 * bajo el [monitor] (disconnect y escrituras se ejecutan fuera).
 */
internal class ConsentTransmissionCoordinator {

    /** Monitor único de todo el protocolo (uso reentrante seguro). */
    val monitor: Any = Any()

    /** Hay un consentimiento adjunto (un [ConsentGatedClient]). */
    private var consentAttached = false

    private var granted = false
    private var epoch = 0L

    /**
     * Costura de PRUEBA (solo tests): pausa la revocación justo
     * DESPUÉS del cambio efectivo del consentimiento y ANTES de que
     * se complete la cancelación del cliente. Nunca se asigna en
     * producción.
     */
    internal var testHookAfterConsentChange: (() -> Unit)? = null

    /** Un [ConsentGatedClient] adjunta su consentimiento. */
    fun attachConsent() {
        synchronized(monitor) {
            consentAttached = true
            granted = false
            epoch++
        }
    }

    /** Concede el consentimiento externo (tras el aviso previo). */
    fun grant() {
        synchronized(monitor) { granted = true }
    }

    /**
     * Cambio efectivo del consentimiento a REVOCADO. Punto de
     * serialización frente al permiso de inicio de escritura: o este
     * cambio va primero (y la autorización se rechaza), o el permiso
     * ya fue concedido (y la revocación cancela en vuelo).
     */
    fun revoke() {
        synchronized(monitor) {
            granted = false
            epoch++
        }
        // Costura de prueba: ventana entre el cambio de consentimiento
        // y la cancelación del cliente.
        testHookAfterConsentChange?.invoke()
    }

    fun isGranted(): Boolean = synchronized(monitor) { granted }

    /**
     * Inicio de solicitud: devuelve el boleto (epoch) vigente con
     * consentimiento, o null si está revocado (la llamada se bloquea).
     */
    fun beginRequest(): Long? = synchronized(monitor) {
        if (!granted) null else epoch
    }

    /**
     * Marca atómica de "solicitud iniciada" (guardia de envío):
     * lanza [CancellationException] si el consentimiento fue
     * revocado antes de esta marca. Devuelve el BOLETO de la
     * solicitud (el epoch que autorizó su inicio), que debe
     * conservarse hasta que termine.
     */
    fun markTransmission(ticket: Long?): Long {
        synchronized(monitor) {
            if (!granted || epoch != ticket) {
                throw CancellationException("Consentimiento externo revocado")
            }
            return epoch
        }
    }

    /** Para delegados sin capa de transmisión (pruebas). */
    fun isRevoked(ticket: Long?): Boolean =
        synchronized(monitor) { !granted || epoch != ticket }

    /**
     * Comprueba el consentimiento desde la capa de transmisión, en el
     * MISMO paso crítico que el permiso de escritura. Sin
     * consentimiento adjunto no hay nada que restringir.
     */
    fun isConsentRevoked(): Boolean =
        synchronized(monitor) { consentAttached && !granted }

    /**
     * La solicitud conserva EXACTAMENTE el consentimiento que autorizó
     * su inicio: concedido y con su boleto ([ticket] == epoch vigente).
     * Una revocación incrementa el epoch de forma IRREVERSIBLE: una
     * concesión posterior habilita solicitudes NUEVAS (con boleto del
     * epoch nuevo), jamás rehabilita solicitudes antiguas.
     */
    fun keepsOriginalConsent(ticket: Long?): Boolean =
        synchronized(monitor) { !consentAttached || (granted && epoch == ticket) }
}
