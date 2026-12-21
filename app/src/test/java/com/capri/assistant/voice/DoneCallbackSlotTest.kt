package com.capri.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Ranura de callback de fin de locución (Etapa 9.9A-F — D-1).
 *
 * Determinista: los casos de concurrencia fuerzan el interleaving
 * con barreras y la detección de bloqueo usa esperas de vigía (no
 * sleeps para sincronizar).
 */
class DoneCallbackSlotTest {

    @Test
    fun elCallbackSeEjecutaFueraDelMonitorDeLaRanura() {
        val slot = DoneCallbackSlot()
        var dentroDelMonitor: Boolean? = null

        slot.register("u1") { dentroDelMonitor = Thread.holdsLock(slot.lock) }
        val completo = slot.complete("u1")

        assertTrue(completo)
        assertEquals(false, dentroDelMonitor)
    }

    @Test
    fun sinInversionDeBloqueosConRegistroConcurrente() {
        // Réplica determinista del escenario AB-BA de D-1: el
        // callback de fin de locución toma un bloqueo externo (como el
        // del controlador de voz) mientras otro hilo mantiene ese
        // bloqueo y necesita el monitor de la ranura. Con el callback
        // invocado BAJO el monitor de la ranura esto es un deadlock;
        // con la corrección, ambos hilos terminan. El interleaving se
        // fuerza con barreras (sin sleeps).
        val slot = DoneCallbackSlot()
        val externo = Any()
        val externoTomado = CountDownLatch(1)
        val callbackIniciado = CountDownLatch(1)
        val callbackHecho = CountDownLatch(1)

        slot.register("u1") {
            callbackIniciado.countDown()
            synchronized(externo) { }
            callbackHecho.countDown()
        }

        val hiloRegistro = Thread {
            synchronized(externo) {
                externoTomado.countDown()
                // Espera a que el callback ya esté intentando el
                // monitor externo: solo entonces se registra u2
                // (necesita el monitor de la ranura).
                callbackIniciado.await()
                slot.register("u2") { }
            }
        }
        val hiloCompleta = Thread {
            externoTomado.await()
            slot.complete("u1")
        }
        hiloRegistro.start()
        hiloCompleta.start()

        assertTrue(
            "el callback no terminó: posible bloqueo",
            callbackHecho.await(5, TimeUnit.SECONDS)
        )
        hiloRegistro.join(1000)
        hiloCompleta.join(1000)
        assertFalse(hiloRegistro.isAlive)
        assertFalse(hiloCompleta.isAlive)
    }

    @Test
    fun locucionesTardiasONoVigentesNoDisparanCallbacks() {
        val slot = DoneCallbackSlot()
        var invocaciones = 0

        slot.register("u1") { invocaciones++ }

        // Un identificador ajeno no dispara nada.
        assertFalse(slot.complete("ajena"))
        // La vigente dispara UNA vez…
        assertTrue(slot.complete("u1"))
        // …y una repetición tardía ya no.
        assertFalse(slot.complete("u1"))
        assertEquals(1, invocaciones)
    }

    @Test
    fun clearCancelaSinInvocar() {
        val slot = DoneCallbackSlot()
        var invocaciones = 0

        slot.register("u1") { invocaciones++ }
        slot.clear()

        assertFalse(slot.complete("u1"))
        assertEquals(0, invocaciones)
    }

    @Test
    fun registrarSustituyeALaLocucionAnterior() {
        val slot = DoneCallbackSlot()
        val llamadas = mutableListOf<String>()

        slot.register("u1") { llamadas.add("antigua") }
        slot.register("u2") { llamadas.add("nueva") }

        assertFalse(slot.complete("u1"))
        assertTrue(slot.complete("u2"))
        assertEquals(listOf("nueva"), llamadas)
    }
}
