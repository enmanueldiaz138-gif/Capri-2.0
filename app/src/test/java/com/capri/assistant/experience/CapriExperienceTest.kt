
package com.capri.assistant.experience

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CapriExperienceTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriExperience.clearAll()
    }

    @Test
    fun experienciaNoNaceConfirmada() {
        val entry = CapriExperience.register("x1", "Una experiencia", ExperienceType.CONVERSATION)

        assertNotNull(entry)
        assertFalse(entry!!.confirmed)

        // La confirmación es una acción explícita.
        val confirmada = CapriExperience.confirm("x1")
        assertNotNull(confirmada)
        assertTrue(confirmada!!.confirmed)
        assertTrue(CapriExperience.getUnconfirmed().isEmpty())
    }

    @Test
    fun idsDuplicadosSeRechazan() {
        assertNotNull(CapriExperience.register("x1", "desc", ExperienceType.DISCOVERY))
        assertNull(CapriExperience.register("x1", "otra", ExperienceType.DISCOVERY))
    }

    @Test
    fun datosEnBlancoSeRechazan() {
        assertNull(CapriExperience.register(" ", "desc", ExperienceType.DISCOVERY))
        assertNull(CapriExperience.register("x1", " ", ExperienceType.DISCOVERY))
    }

    @Test
    fun importanciaSeLimitaAlRango() {
        val entry = CapriExperience.register("x1", "desc", ExperienceType.ACHIEVEMENT, importance = 99)
        assertEquals(10, entry!!.importance)
    }

    @Test
    fun expulsionConservaLasImportantes() {
        for (i in 1..60) {
            CapriExperience.register("p$i", "poco importante $i", ExperienceType.CONVERSATION, importance = 1)
        }
        for (i in 1..5) {
            CapriExperience.register("i$i", "importante $i", ExperienceType.ACHIEVEMENT, importance = 10)
        }

        assertTrue(CapriExperience.getExperienceCount() <= 60)

        // Las importantes sobreviven; las menos importantes
        // y más antiguas fueron expulsadas.
        assertNotNull(CapriExperience.getById("i1"))
        assertNull(CapriExperience.getById("p1"))
    }

    @Test
    fun recientesPrimero() {
        CapriExperience.register("x1", "una", ExperienceType.CONVERSATION)
        CapriExperience.register("x2", "dos", ExperienceType.CONVERSATION)
        CapriExperience.register("x3", "tres", ExperienceType.CONVERSATION)

        val recientes = CapriExperience.getRecent(2)

        assertEquals("x3", recientes[0].id)
        assertEquals("x2", recientes[1].id)
    }

    @Test
    fun eliminarExperiencia() {
        CapriExperience.register("x1", "desc", ExperienceType.REFLECTION)

        assertTrue(CapriExperience.remove("x1"))
        assertNull(CapriExperience.getById("x1"))
    }
}
