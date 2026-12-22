package com.capri.assistant.voice

/**
 * RANURA DE CALLBACK DE FIN DE LOCUCIÓN (Etapa 9.9A-F — D-1).
 *
 * Mecanismo único de despacho del callback de fin de locución de
 * [AndroidTtsEngine]. Contrato de concurrencia:
 *
 *  - Los datos se capturan y validan BAJO su propio bloqueo.
 *  - El callback se invoca SIEMPRE FUERA de ese bloqueo: quien lo
 *    reciba puede tomar sus propios bloqueos (p. ej. el del
 *    controlador de voz) sin riesgo de inversión de orden (AB-BA).
 *  - Tras [clear] (fallo o `shutdown`) no se invoca ningún callback.
 */
internal class DoneCallbackSlot(internal val lock: Any = Any()) {

    private var callback: ((String) -> Unit)? = null
    private var utteranceId: String? = null

    /** Registra (o sustituye) el callback de la locución [utteranceId]. */
    fun register(utteranceId: String, callback: (String) -> Unit) {
        synchronized(lock) {
            this.utteranceId = utteranceId
            this.callback = callback
        }
    }

    /**
     * Completa la locución [utteranceId]: si es la vigente, captura
     * el callback bajo el bloqueo, lo limpia y lo invoca FUERA de
     * él. Un identificador ajeno o repetido no dispara nada.
     *
     * @return `true` si había un callback vigente que se invocó.
     */
    fun complete(utteranceId: String): Boolean {
        val cb: ((String) -> Unit)?
        synchronized(lock) {
            if (utteranceId != this.utteranceId) return false
            cb = callback
            callback = null
            this.utteranceId = null
        }
        // FUERA del bloqueo (corrección D-1): el callback puede tomar
        // los bloqueos del controlador de voz sin formar un ciclo.
        cb?.invoke(utteranceId)
        return true
    }

    /**
     * Limpieza SELECTIVA sin invocar: solo retira el callback si
     * [utteranceId] es la locución vigente. Una locución posterior
     * jamás se ve afectada (O-1).
     */
    fun clear(utteranceId: String) {
        synchronized(lock) {
            if (utteranceId == this.utteranceId) {
                callback = null
                this.utteranceId = null
            }
        }
    }

    /** Limpieza total sin invocar (fallo de solicitud o liberación). */
    fun clear() {
        synchronized(lock) {
            callback = null
            utteranceId = null
        }
    }
}
