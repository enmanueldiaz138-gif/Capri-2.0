
package com.capri.assistant.values

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reglas de protección de acciones:
 * validación antes de ejecutar, autorización
 * explícita para datos privados.
 */
class CapriValuesTest {

    @Test
    fun sinPermisoNuncaSePuedeActuar() {
        assertFalse(CapriValues.canPerformAction(false, false, false))
        assertFalse(CapriValues.canPerformAction(false, true, true))
    }

    @Test
    fun datosPrivadosRequierenAutorizacionExplicita() {
        assertFalse(CapriValues.canPerformAction(true, true, false))
        assertTrue(CapriValues.canPerformAction(true, true, true))
    }

    @Test
    fun sinDatosPrivadosBastaElPermiso() {
        assertTrue(CapriValues.canPerformAction(true, false, false))
        assertTrue(CapriValues.canPerformAction(true, false, true))
    }

    @Test
    fun laPrivacidadSeRespetaSiempre() {
        assertTrue(CapriValues.respectPrivacy())
    }
}
