package com.capri.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Solicitud de locución con limpieza de callback (Etapa 9.9A-O1).
 *
 * Cubre el contrato exigido: un resultado distinto de SUCCESS
 * devuelve false, retira el callback de ESA locución sin invocarlo,
 * jamás afecta a una locución posterior y no introduce duplicados.
 * Determinista: sin temporizaciones.
 */
class SolicitudLocucionTest {

    private val exitoso = 0
    private val fallido = -1

    @Test
    fun unResultadoDistintoDeSuccessDevuelveFalse() {
        val slot = DoneCallbackSlot()

        val ok = solicitarLocucion(slot, "u1", { }, exitoso) { fallido }

        assertFalse(ok)
    }

    @Test
    fun elCallbackDeLaLocucionFallidaQuedaLimpiado() {
        val slot = DoneCallbackSlot()
        var invocaciones = 0

        val ok = solicitarLocucion(slot, "u1", { invocaciones++ }, exitoso) { fallido }

        assertFalse(ok)
        // La locución fallida ya no está registrada: ni una
        // finalización tardía la dispara.
        assertFalse(slot.complete("u1"))
        assertEquals(0, invocaciones)
    }

    @Test
    fun unaFinalizacionTardiaNoInvocaElCallbackAnterior() {
        val slot = DoneCallbackSlot()
        val llamadas = mutableListOf<String>()

        solicitarLocucion(slot, "u1", { llamadas.add("anterior") }, exitoso) { fallido }
        // Locución posterior vigente…
        solicitarLocucion(slot, "u2", { llamadas.add("nueva") }, exitoso) { exitoso }

        // …mientras una finalización tardía de la fallida no hace nada.
        assertFalse(slot.complete("u1"))
        assertTrue(slot.complete("u2"))
        assertEquals(listOf("nueva"), llamadas)
    }

    @Test
    fun unaLocucionPosteriorRegistraYEjecutaSuPropioCallback() {
        val slot = DoneCallbackSlot()
        val llamadas = mutableListOf<String>()

        assertFalse(solicitarLocucion(slot, "u1", { llamadas.add("u1") }, exitoso) { fallido })
        assertTrue(solicitarLocucion(slot, "u2", { llamadas.add("u2") }, exitoso) { exitoso })

        assertTrue(slot.complete("u2"))
        assertEquals(listOf("u2"), llamadas)
    }

    @Test
    fun stopYShutdownSiguenLimpiandoCallbacks() {
        val slot = DoneCallbackSlot()
        var invocaciones = 0

        // Shutdown: limpieza total sin invocar.
        solicitarLocucion(slot, "u1", { invocaciones++ }, exitoso) { exitoso }
        slot.clear()
        assertFalse(slot.complete("u1"))
        assertEquals(0, invocaciones)

        // STOP (finalización nunca llega): una solicitud nueva
        // sustituye y la tardía no invoca la anterior.
        solicitarLocucion(slot, "u2", { invocaciones++ }, exitoso) { exitoso }
        solicitarLocucion(slot, "u3", { invocaciones++ }, exitoso) { exitoso }
        assertFalse(slot.complete("u2"))
        assertTrue(slot.complete("u3"))
        assertEquals(1, invocaciones)
    }

    @Test
    fun noSeIntroducenDuplicados() {
        val slot = DoneCallbackSlot()
        var invocaciones = 0

        solicitarLocucion(slot, "u1", { invocaciones++ }, exitoso) { exitoso }
        // Repeticiones tardías: a lo sumo UNA invocación.
        slot.complete("u1")
        assertFalse(slot.complete("u1"))
        assertFalse(slot.complete("u1"))
        assertEquals(1, invocaciones)
    }

    @Test
    fun laLimpiezaSelectivaNoTocaUnaLocucionPosterior() {
        val slot = DoneCallbackSlot()
        val llamadas = mutableListOf<String>()

        solicitarLocucion(slot, "u1", { llamadas.add("u1") }, exitoso) { fallido }
        solicitarLocucion(slot, "u2", { llamadas.add("u2") }, exitoso) { exitoso }

        // Una limpieza tardía de la locución fallida no puede tocar
        // a la posterior, que sigue viva y se ejecuta.
        slot.clear("u1")
        assertTrue(slot.complete("u2"))
        assertEquals(listOf("u2"), llamadas)
    }

    @Test
    fun unaExcepcionDeLaSolicitudLimpiaYDevuelveFalse() {
        val slot = DoneCallbackSlot()
        var invocaciones = 0

        val ok = solicitarLocucion(slot, "u1", { invocaciones++ }, exitoso) {
            throw IllegalStateException("fallo síncrono")
        }

        assertFalse(ok)
        assertFalse(slot.complete("u1"))
        assertEquals(0, invocaciones)
    }
}
