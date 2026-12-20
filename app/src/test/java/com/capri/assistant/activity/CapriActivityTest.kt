
package com.capri.assistant.activity

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Máquina de estados de tareas:
 * transiciones válidas, actualización por id
 * y capacidad STOP.
 */
class CapriActivityTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriActivity.clearAll()
    }

    @Test
    fun idsDuplicadosSeRechazan() {
        assertNotNull(CapriActivity.createTask("t1", "Primera"))
        assertNull(CapriActivity.createTask("t1", "Duplicada"))
    }

    @Test
    fun datosEnBlancoSeRechazan() {
        assertNull(CapriActivity.createTask(" ", "Descripción"))
        assertNull(CapriActivity.createTask("t1", "  "))
    }

    @Test
    fun cicloDeVidaValido() {
        CapriActivity.createTask("t1", "Tarea")

        assertNotNull(CapriActivity.startTask("t1"))
        assertEquals(CapriTaskStatus.RUNNING, CapriActivity.getTask("t1")!!.status)

        assertNotNull(CapriActivity.pauseTask("t1"))
        assertEquals(CapriTaskStatus.PAUSED, CapriActivity.getTask("t1")!!.status)

        assertNotNull(CapriActivity.startTask("t1"))
        assertNotNull(CapriActivity.completeTask("t1"))
        assertEquals(CapriTaskStatus.COMPLETED, CapriActivity.getTask("t1")!!.status)
    }

    @Test
    fun transicionesInvalidasSeRechazan() {
        CapriActivity.createTask("t1", "Tarea")
        CapriActivity.completeTask("t1")

        // Un estado terminal no acepta más transiciones.
        assertNull(CapriActivity.updateStatus("t1", CapriTaskStatus.RUNNING))
        assertNull(CapriActivity.updateStatus("t1", CapriTaskStatus.COMPLETED))
        assertNull(CapriActivity.startTask("t1"))
        assertNull(CapriActivity.completeTask("t1"))
        assertNull(CapriActivity.failTask("t1"))
    }

    @Test
    fun actualizarPorIdNoSobrescribeDatos() {
        CapriActivity.createTask("t1", "Descripción original", importance = 7)

        // Una copia antigua y manipulada no debe poder
        // pisar los datos almacenados.
        val copiaAntigua = CapriActivityTask(
            id = "t1",
            description = "MANIPULADA",
            status = CapriTaskStatus.PENDING,
            importance = 1
        )

        val actualizada = CapriActivity.updateStatus(
            copiaAntigua.id, CapriTaskStatus.RUNNING
        )

        assertNotNull(actualizada)
        assertEquals("Descripción original", actualizada!!.description)
        assertEquals(7, actualizada.importance)
        assertEquals(CapriTaskStatus.RUNNING, actualizada.status)
    }

    @Test
    fun pausaSoloEnEjecucionYSiSePermite() {
        CapriActivity.createTask("t1", "Pausable")
        CapriActivity.createTask("t2", "No pausable", canPause = false)

        // En PENDING no se puede pausar.
        assertNull(CapriActivity.pauseTask("t1"))

        CapriActivity.startTask("t1")
        CapriActivity.startTask("t2")

        assertNotNull(CapriActivity.pauseTask("t1"))
        assertNull(CapriActivity.pauseTask("t2"))
    }

    @Test
    fun stopCancelaSoloPendientes() {
        CapriActivity.createTask("a", "En ejecución")
        CapriActivity.createTask("b", "Pendiente 1")
        CapriActivity.createTask("c", "Pendiente 2")
        CapriActivity.startTask("a")

        val canceladas = CapriActivity.stopPendingTasks()

        assertEquals(2, canceladas)
        assertEquals(CapriTaskStatus.RUNNING, CapriActivity.getTask("a")!!.status)
        assertEquals(CapriTaskStatus.CANCELLED, CapriActivity.getTask("b")!!.status)
        assertEquals(CapriTaskStatus.CANCELLED, CapriActivity.getTask("c")!!.status)
    }

    @Test
    fun cancelarTareaEnEjecucionEstaProhibido() {
        CapriActivity.createTask("t1", "Tarea")
        CapriActivity.startTask("t1")

        assertNull(CapriActivity.cancelTask("t1"))
        assertEquals(CapriTaskStatus.RUNNING, CapriActivity.getTask("t1")!!.status)
    }

    @Test
    fun cancelarTareaPendienteOPausada() {
        CapriActivity.createTask("t1", "Pendiente")
        assertNotNull(CapriActivity.cancelTask("t1"))
        assertEquals(CapriTaskStatus.CANCELLED, CapriActivity.getTask("t1")!!.status)

        CapriActivity.createTask("t2", "Pausable")
        CapriActivity.startTask("t2")
        CapriActivity.pauseTask("t2")
        assertNotNull(CapriActivity.cancelTask("t2"))
    }

    @Test
    fun topeDeTareasSinEliminarActivas() {
        for (i in 1..30) {
            assertNotNull(CapriActivity.createTask("t$i", "Tarea $i"))
        }

        // Sin tareas terminales no hay nada que expulsar.
        assertNull(CapriActivity.createTask("t31", "Sobrante"))

        // Al terminar una, sí cabe una nueva.
        CapriActivity.completeTask("t1")
        assertNotNull(CapriActivity.createTask("t31", "Sobrante"))
        assertTrue(CapriActivity.getTaskCount() <= 30)
    }

    @Test
    fun noSeEliminanTareasEnEjecucion() {
        CapriActivity.createTask("t1", "Tarea")
        CapriActivity.startTask("t1")

        assertFalse(CapriActivity.removeTask("t1"))
        assertTrue(CapriActivity.isBusy())
    }
}
