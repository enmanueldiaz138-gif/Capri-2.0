
package com.capri.assistant.initiative

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CapriInitiativeTest {

    @Before
    fun preparar() {
        limpiar()
    }

    @After
    fun limpiar() {
        CapriInitiative.clearAll()
    }

    @Test
    fun crearPropuesta() {
        val propuesta = CapriInitiative.createProposal("Explorar el espacio", "Curiosidad", 7)

        assertNotNull(propuesta)
        assertEquals(ProposalStatus.PENDING, propuesta!!.status)
    }

    @Test
    fun titulosPendientesDuplicadosSeRechazan() {
        assertNotNull(CapriInitiative.createProposal("Título", "razón", 5))
        assertNull(CapriInitiative.createProposal("título", "otra razón", 8))
    }

    @Test
    fun datosEnBlancoSeRechazan() {
        assertNull(CapriInitiative.createProposal(" ", "razón", 5))
        assertNull(CapriInitiative.createProposal("Título", " ", 5))
    }

    @Test
    fun sugerenciaRequiereDisponibilidadEImportancia() {
        val propuesta = CapriInitiative.createProposal("Título", "razón", 4)!!

        assertFalse(CapriInitiative.shouldSuggest(propuesta, userIsBusy = false))
        assertFalse(CapriInitiative.shouldSuggest(propuesta, userIsBusy = true))

        val importante = CapriInitiative.createProposal("Importante", "razón", 5)!!
        assertTrue(CapriInitiative.shouldSuggest(importante, userIsBusy = false))
    }

    @Test
    fun soloSeTransicionaDesdePendiente() {
        val propuesta = CapriInitiative.createProposal("Título", "razón", 5)!!

        val aceptada = CapriInitiative.acceptProposal(propuesta.id)
        assertEquals(ProposalStatus.ACCEPTED, aceptada!!.status)

        assertNull(CapriInitiative.acceptProposal(propuesta.id))
        assertNull(CapriInitiative.rejectProposal(propuesta.id))
    }

    @Test
    fun propuestaAceptadaNoSeSugiere() {
        val propuesta = CapriInitiative.createProposal("Título", "razón", 8)!!
        CapriInitiative.acceptProposal(propuesta.id)

        val actualizada = CapriInitiative.getProposal(propuesta.id)!!
        assertFalse(CapriInitiative.shouldSuggest(actualizada, userIsBusy = false))
    }

    @Test
    fun almacenLimitadoConservaPendientes() {
        for (i in 1..25) {
            val p = CapriInitiative.createProposal("Vieja $i", "razón", 2)!!
            CapriInitiative.acceptProposal(p.id)
        }
        CapriInitiative.createProposal("Pendiente importante", "razón", 9)

        for (i in 1..15) {
            CapriInitiative.createProposal("Nueva $i", "razón", 1)
        }

        assertTrue(CapriInitiative.getProposalCount() <= 30)

        val pendiente = CapriInitiative.getAllProposals().find {
            it.title == "Pendiente importante"
        }
        assertNotNull("La propuesta pendiente importante fue expulsada", pendiente)
    }
}
