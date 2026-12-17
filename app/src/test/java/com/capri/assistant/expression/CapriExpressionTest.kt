
package com.capri.assistant.expression

import com.capri.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Test

class CapriExpressionTest {

    @Test
    fun correspondenciasVisualesConservadas() {
        assertEquals(R.drawable.capri_normal, CapriExpression.imageFor(CapriExpressionState.NORMAL))
        assertEquals(R.drawable.capri_feliz, CapriExpression.imageFor(CapriExpressionState.HAPPY))
        assertEquals(R.drawable.capri_seria, CapriExpression.imageFor(CapriExpressionState.THINKING))
        assertEquals(R.drawable.capri_curiosa, CapriExpression.imageFor(CapriExpressionState.CURIOUS))
        assertEquals(R.drawable.capri_sorprendida, CapriExpression.imageFor(CapriExpressionState.SURPRISED))
        assertEquals(R.drawable.capri_enojada, CapriExpression.imageFor(CapriExpressionState.ANGRY))
    }

    @Test
    fun cadaEstadoTieneImagenPropia() {
        val imagenes = CapriExpressionState.values().map { CapriExpression.imageFor(it) }

        assertEquals(CapriExpressionState.values().size, imagenes.size)
        assertEquals(imagenes.size, imagenes.toSet().size)
    }
}
