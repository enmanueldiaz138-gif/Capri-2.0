
package com.capri.assistant.interests

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CapriInterestsTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriInterests.resetToInitial()
    }

    @Test
    fun interesesInicialesPresentes() {
        assertEquals(7, CapriInterests.getInitialInterests().size)
        assertEquals(7, CapriInterests.getInterestCount())
        assertNotNull(CapriInterests.getInterest("música"))
    }

    @Test
    fun evidenciaCreaInteresEnExploracion() {
        val entry = CapriInterests.registerEvidence(
            "Astronomía", "Estrellas y planetas", "e1", InterestSource.CONVERSATION
        )

        assertNotNull(entry)
        assertEquals(InterestStatus.EXPLORING, entry!!.status)
        assertEquals(1, entry.evidenceCount)
    }

    @Test
    fun transicionesDeNivelPorEvidencia() {
        CapriInterests.registerEvidence("Ajedrez", "Juego de estrategia", "e1", InterestSource.CONVERSATION)
        CapriInterests.registerEvidence("Ajedrez", "Juego de estrategia", "e2", InterestSource.CONVERSATION)

        val tercera = CapriInterests.registerEvidence(
            "Ajedrez", "Juego de estrategia", "e3", InterestSource.CONVERSATION
        )
        assertEquals(InterestStatus.DEVELOPING, tercera!!.status)

        CapriInterests.registerEvidence("Ajedrez", "Juego de estrategia", "e4", InterestSource.CONVERSATION)
        val quinta = CapriInterests.registerEvidence(
            "Ajedrez", "Juego de estrategia", "e5", InterestSource.CONVERSATION
        )
        assertEquals(InterestStatus.ESTABLISHED, quinta!!.status)
    }

    @Test
    fun evidenciaDuplicadaSeIgnora() {
        CapriInterests.registerEvidence("Ajedrez", "desc", "e1", InterestSource.CONVERSATION)
        assertNull(
            CapriInterests.registerEvidence("Ajedrez", "desc", "e1", InterestSource.CONVERSATION)
        )
        assertEquals(1, CapriInterests.getEvidenceCount("ajedrez"))
    }

    @Test
    fun fuenteInicialNoRegistraEvidencias() {
        assertNull(
            CapriInterests.registerEvidence("Música", "desc", "e1", InterestSource.INITIAL)
        )
    }

    @Test
    fun interesAbandonadoNoSeReactiva() {
        CapriInterests.registerEvidence("Boxeo", "Deporte de contacto", "e1", InterestSource.CONVERSATION)
        assertTrue(CapriInterests.retireInterest("boxeo"))

        assertNull(
            CapriInterests.registerEvidence("Boxeo", "Deporte de contacto", "e2", InterestSource.CONVERSATION)
        )
        assertEquals(
            InterestStatus.INACTIVE,
            CapriInterests.getInterest("Boxeo")!!.status
        )
    }

    @Test
    fun interesAbandonadoSePuedeRestaurar() {
        CapriInterests.registerEvidence("Boxeo", "desc", "e1", InterestSource.CONVERSATION)
        CapriInterests.retireInterest("boxeo")

        assertTrue(CapriInterests.restoreInterest("Boxeo"))
        assertEquals(
            InterestStatus.EXPLORING,
            CapriInterests.getInterest("Boxeo")!!.status
        )
    }

    @Test
    fun almacenLimitadoConservaIniciales() {
        for (i in 1..60) {
            CapriInterests.registerEvidence(
                "Tema $i", "Descripción $i", "e$i", InterestSource.CONVERSATION
            )
        }

        assertTrue(CapriInterests.getInterestCount() <= 50)

        // Los intereses iniciales nunca se expulsan.
        for (inicial in CapriInterests.getInitialInterests()) {
            assertNotNull(
                "El interés inicial ${inicial.name} fue eliminado",
                CapriInterests.getInterest(inicial.name)
            )
        }
    }

    @Test
    fun reinicioALosIniciales() {
        CapriInterests.registerEvidence("Temporal", "desc", "e1", InterestSource.CONVERSATION)
        CapriInterests.resetToInitial()

        assertEquals(7, CapriInterests.getInterestCount())
        assertNull(CapriInterests.getInterest("Temporal"))
        assertEquals(0, CapriInterests.getEvidenceCount("música"))
    }

    @Test
    fun abandonarYRestaurarConLimites() {
        assertFalse(CapriInterests.retireInterest("No existe"))
        assertFalse(CapriInterests.restoreInterest("No existe"))

        CapriInterests.retireInterest("Música")
        assertFalse(CapriInterests.retireInterest("Música"))
    }
}
