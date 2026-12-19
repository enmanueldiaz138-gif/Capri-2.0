
package com.capri.assistant.learning

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CapriLearningTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriLearning.clearAll()
    }

    @Test
    fun observacionInicialCreaHipotesis() {
        val entry = CapriLearning.observe(
            "l1", "e1", LearningSubject.USER, "Le gusta el café"
        )

        assertNotNull(entry)
        assertEquals(LearningStatus.HYPOTHESIS, entry!!.status)
        assertEquals(1, entry.evidenceCount)
    }

    @Test
    fun evidenciaDuplicadaSeIgnora() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Le gusta el café")

        val duplicada = CapriLearning.observe(
            "l1", "e1", LearningSubject.USER, "Le gusta el café"
        )

        assertNull(duplicada)
        assertEquals(1, CapriLearning.getEvidenceCount("l1", LearningSubject.USER))
    }

    @Test
    fun transicionesDeNivelPorEvidencia() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Observación")
        CapriLearning.observe("l1", "e2", LearningSubject.USER, "Observación")

        val tercera = CapriLearning.observe("l1", "e3", LearningSubject.USER, "Observación")
        assertEquals(LearningStatus.DEVELOPING, tercera!!.status)

        CapriLearning.observe("l1", "e4", LearningSubject.USER, "Observación")
        val quinta = CapriLearning.observe("l1", "e5", LearningSubject.USER, "Observación")

        assertEquals(LearningStatus.ESTABLISHED, quinta!!.status)
        assertEquals(5, quinta.evidenceCount)
    }

    @Test
    fun entradaRechazadaNuncaSeReactiva() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Observación")
        assertTrue(CapriLearning.reject("l1", LearningSubject.USER))

        val reactivacion = CapriLearning.observe(
            "l1", "e2", LearningSubject.USER, "Observación nueva"
        )

        assertNull(reactivacion)

        val entry = CapriLearning.getBySubject(LearningSubject.USER).first()
        assertEquals(LearningStatus.REJECTED, entry.status)
    }

    @Test
    fun rechazoAmbiguoPorIdSinSujeto() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Del usuario")
        CapriLearning.observe("l1", "e2", LearningSubject.CAPRI, "De Capri")

        // Dos sujetos comparten el id: el rechazo sin sujeto falla.
        assertFalse(CapriLearning.reject("l1"))

        // Con sujeto explícito funciona.
        assertTrue(CapriLearning.reject("l1", LearningSubject.CAPRI))
    }

    @Test
    fun correccionReiniciaElRespaldo() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Le gusta el café")
        CapriLearning.observe("l1", "e2", LearningSubject.USER, "Le gusta el café")
        CapriLearning.observe("l1", "e3", LearningSubject.USER, "Le gusta el café")

        val corregido = CapriLearning.correct(
            "l1", LearningSubject.USER, "Le gusta el té"
        )

        assertNotNull(corregido)
        assertEquals("Le gusta el té", corregido!!.observation)
        assertEquals(LearningStatus.HYPOTHESIS, corregido.status)
        assertEquals(0, corregido.evidenceCount)
    }

    @Test
    fun correccionSobreRechazadoSeRechaza() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Observación")
        CapriLearning.reject("l1", LearningSubject.USER)

        assertNull(
            CapriLearning.correct("l1", LearningSubject.USER, "Corrección")
        )
    }

    @Test
    fun datosPrivadosSinAutorizacionSeRechazan() {
        assertNull(
            CapriLearning.observe(
                "l1", "e1", LearningSubject.USER, "Dato privado",
                containsPrivateData = true, authorized = false
            )
        )

        assertNotNull(
            CapriLearning.observe(
                "l1", "e2", LearningSubject.USER, "Dato privado",
                containsPrivateData = true, authorized = true
            )
        )
    }

    @Test
    fun almacenLimitadoConservaEstablecidos() {
        // Un aprendizaje establecido de referencia.
        for (i in 1..5) {
            CapriLearning.observe("l0", "e$i", LearningSubject.USER, "Establecido")
        }
        assertEquals(
            LearningStatus.ESTABLISHED,
            CapriLearning.getBySubject(LearningSubject.USER).first().status
        )

        // Inundación de hipótesis nuevas.
        for (i in 1..70) {
            CapriLearning.observe("h$i", "e$i", LearningSubject.USER, "Hipótesis $i")
        }

        val todos = CapriLearning.getAll()
        assertTrue("Tamaño ${todos.size} excede el tope", todos.size <= 50)

        val establecido = todos.find { it.id == "l0" }
        assertNotNull("El aprendizaje establecido fue eliminado", establecido)
        assertEquals(LearningStatus.ESTABLISHED, establecido!!.status)
    }

    @Test
    fun evidenciaSaturadaSeIgnora() {
        CapriLearning.observe("l1", "e1", LearningSubject.USER, "Observación")

        for (i in 2..40) {
            CapriLearning.observe("l1", "e$i", LearningSubject.USER, "Observación")
        }

        assertTrue(
            CapriLearning.getEvidenceCount("l1", LearningSubject.USER) <= 25
        )
    }
}
