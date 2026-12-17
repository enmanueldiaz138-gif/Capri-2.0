
package com.capri.assistant.context

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CapriContextManagerTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriContextManager.clear()
    }

    @Test
    fun registroYDeduplicacion() {
        assertNotNull(CapriContextManager.register("c1", "Hola", ContextType.USER_MESSAGE))
        assertNull(CapriContextManager.register("c1", "Otra vez", ContextType.USER_MESSAGE))
        assertEquals(1, CapriContextManager.getEntryCount())
    }

    @Test
    fun datosEnBlancoSeRechazan() {
        assertNull(CapriContextManager.register(" ", "contenido", ContextType.TOPIC))
        assertNull(CapriContextManager.register("c1", "  ", ContextType.TOPIC))
    }

    @Test
    fun importanciaSeLimitaAlRango() {
        val alta = CapriContextManager.register("c1", "x", ContextType.EVENT, importance = 99)
        val baja = CapriContextManager.register("c2", "y", ContextType.EVENT, importance = -3)

        assertEquals(10, alta!!.importance)
        assertEquals(1, baja!!.importance)
    }

    @Test
    fun almacenLimitadoADe40() {
        for (i in 1..45) {
            CapriContextManager.register("c$i", "entrada $i", ContextType.USER_MESSAGE)
        }

        assertEquals(40, CapriContextManager.getEntryCount())
        // La entrada más antigua fue expulsada.
        assertNull(CapriContextManager.getAll().find { it.id == "c1" })
    }

    @Test
    fun recientesPrimero() {
        CapriContextManager.register("c1", "primera", ContextType.USER_MESSAGE)
        CapriContextManager.register("c2", "segunda", ContextType.USER_MESSAGE)
        CapriContextManager.register("c3", "tercera", ContextType.USER_MESSAGE)

        val recientes = CapriContextManager.getRecent(2)

        assertEquals(2, recientes.size)
        assertEquals("c3", recientes[0].id)
        assertEquals("c2", recientes[1].id)
    }

    @Test
    fun consultaPorTipoEImportancia() {
        CapriContextManager.register("c1", "a", ContextType.USER_MESSAGE, importance = 8)
        CapriContextManager.register("c2", "b", ContextType.TOPIC, importance = 3)

        assertEquals(1, CapriContextManager.getByType(ContextType.TOPIC).size)
        assertEquals(1, CapriContextManager.getImportant(7).size)
    }

    @Test
    fun limpiarVaciaElContexto() {
        CapriContextManager.register("c1", "a", ContextType.USER_MESSAGE)
        CapriContextManager.clear()

        assertEquals(0, CapriContextManager.getEntryCount())
        assertTrue(CapriContextManager.getAll().isEmpty())
    }
}
