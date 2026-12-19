
package com.capri.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contratos del motor de inteligencia (Etapa 1).
 */
class CapriAiContractTest {

    @Test
    fun successTransportaElTexto() {
        val result: AiResult = AiResult.Success("Hola desde el modelo")

        assertTrue(result is AiResult.Success)
        assertEquals("Hola desde el modelo", (result as AiResult.Success).text)
    }

    @Test
    fun httpErrorTransportaElCodigo() {
        val result: AiResult = AiResult.HttpError(503)

        assertTrue(result is AiResult.HttpError)
        assertEquals(503, (result as AiResult.HttpError).code)
    }

    @Test
    fun estadosDeFalloSonSingletones() {
        assertSame(AiResult.Timeout, AiResult.Timeout)
        assertSame(AiResult.NetworkError, AiResult.NetworkError)
        assertSame(AiResult.InvalidResponse, AiResult.InvalidResponse)
    }

    @Test
    fun todosLosEstadosDefinidosEstanDisponibles() {
        val estados = listOf<AiResult>(
            AiResult.Success("ok"),
            AiResult.Timeout,
            AiResult.NetworkError,
            AiResult.HttpError(500),
            AiResult.InvalidResponse
        )

        assertEquals(5, estados.size)
    }

    @Test
    fun aiRequestLlevaMensajeYContexto() {
        val request = AiRequest(message = "hola", context = "IDENTIDAD: ...")

        assertEquals("hola", request.message)
        assertEquals("IDENTIDAD: ...", request.context)

        // Contexto vacío por defecto.
        assertEquals("", AiRequest(message = "x").context)
    }

    @Test
    fun aiRequestSeparaMensajeHistorialYContexto() {
        val turno = AiTurn(author = AiTurnAuthor.USER, text = "previo")

        val request = AiRequest(
            message = "actual",
            history = listOf(turno),
            context = "IDENTIDAD: ..."
        )

        // Los tres campos son independientes.
        assertEquals("actual", request.message)
        assertEquals(listOf(turno), request.history)
        assertEquals("IDENTIDAD: ...", request.context)

        // Por defecto: sin historial.
        assertTrue(AiRequest(message = "x").history.isEmpty())
    }

    @Test
    fun aiTurnLlevaAutorYTexto() {
        val turno = AiTurn(author = AiTurnAuthor.CAPRI, text = "hola")

        assertEquals(AiTurnAuthor.CAPRI, turno.author)
        assertEquals("hola", turno.text)
        assertEquals(2, AiTurnAuthor.values().size)
    }

    @Test
    fun limitesDelContratoEstanDefinidosYSonCoherentes() {
        // Límite de respuesta documentado para el puente.
        assertTrue(MAX_REPLY_LENGTH in 1..20000)

        // Historial limitado en cantidad y en tamaño por turno.
        assertTrue(MAX_HISTORY_TURNS in 1..50)
        assertTrue(MAX_TURN_LENGTH in 1..MAX_REPLY_LENGTH)
    }

    @Test
    fun origenesDistinguenMotorLocalYExterno() {
        assertEquals(2, CapriReplyOrigin.values().size)
        assertNotNull(CapriReplyOrigin.LOCAL_ENGINE)
        assertNotNull(CapriReplyOrigin.AI_ENGINE)
    }

    @Test
    fun fakeCapturaPeticionesYGuionizaResultados() {
        val fake = FakeCapriAiClient()

        fake.enqueue(AiResult.Success("primera"))
        fake.enqueue(AiResult.Timeout)

        val primera = fake.ask(AiRequest("uno"))
        val segunda = fake.ask(AiRequest("dos"))
        // Sin guión: usa el resultado por defecto.
        val tercera = fake.ask(AiRequest("tres"))

        assertEquals("primera", (primera as AiResult.Success).text)
        assertSame(AiResult.Timeout, segunda)
        assertSame(AiResult.InvalidResponse, tercera)

        assertEquals(3, fake.requests.size)
        assertEquals("uno", fake.requests[0].message)
        assertEquals("tres", fake.requests[2].message)
    }

    @Test
    fun fakeRespetaElResultadoPorDefectoConfigurado() {
        val fake = FakeCapriAiClient()
        fake.defaultResult = AiResult.NetworkError

        assertSame(AiResult.NetworkError, fake.ask(AiRequest("x")))
    }

    // ---------------------------------------------------------------
    // Contrato de respuesta {"reply","model","origin"}: `model` es
    // OBLIGATORIO y debe ser una cadena no vacía ni en blanco.
    // ---------------------------------------------------------------

    @Test
    fun parseRechazaRespuestaSinModel() {
        assertNull(CapriAiJson.parseReply("""{"reply":"hola","origin":"grok"}"""))
    }

    @Test
    fun parseRechazaModelVacio() {
        assertNull(CapriAiJson.parseReply("""{"reply":"hola","model":"","origin":"grok"}"""))
    }

    @Test
    fun parseRechazaModelSoloEspacios() {
        assertNull(CapriAiJson.parseReply("""{"reply":"hola","model":"   ","origin":"grok"}"""))
    }

    @Test
    fun parseRechazaModelNumerico() {
        assertNull(CapriAiJson.parseReply("""{"reply":"hola","model":42,"origin":"grok"}"""))
    }

    @Test
    fun parseRechazaModelNull() {
        assertNull(CapriAiJson.parseReply("""{"reply":"hola","model":null,"origin":"grok"}"""))
    }

    @Test
    fun parseAceptaRespuestaConModelTextual() {
        val reply = CapriAiJson
            .parseReply("""{"reply":"hola","model":"grok-4.7","origin":"grok"}""")
        assertNotNull("Una respuesta completa con model textual debe aceptarse", reply)
        assertEquals("hola", reply!!.reply)
        assertEquals("grok-4.7", reply.model)
        assertEquals("grok", reply.origin)
    }

    @Test
    fun parseRechazaRaizQueNoEsObjeto() {
        assertNull(CapriAiJson.parseReply("[]"))
        assertNull(CapriAiJson.parseReply(""""hola""""))
        assertNull(CapriAiJson.parseReply("42"))
        assertNull(CapriAiJson.parseReply("true"))
        assertNull(CapriAiJson.parseReply(""))
    }

    @Test
    fun parseRechazaReplyUOriginAusentes() {
        assertNull(CapriAiJson.parseReply("""{"model":"m","origin":"grok"}"""))
        assertNull(CapriAiJson.parseReply("""{"reply":"x","model":"m"}"""))
    }

    @Test
    fun parseRechazaTiposInesperadosEnReplyYOrigin() {
        assertNull(CapriAiJson.parseReply("""{"reply":[1,2],"model":"m","origin":"grok"}"""))
        assertNull(CapriAiJson.parseReply("""{"reply":"x","model":"m","origin":7}"""))
        assertNull(CapriAiJson.parseReply("""{"reply":true,"model":false,"origin":"grok"}"""))
    }
}
