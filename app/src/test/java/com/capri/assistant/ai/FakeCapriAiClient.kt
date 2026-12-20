
package com.capri.assistant.ai

/**
 * Cliente de IA simulado para pruebas (NO forma parte de la app).
 *
 * Permite guionizar resultados y capturar las peticiones
 * que el núcleo envía al motor de inteligencia.
 */
class FakeCapriAiClient(
    private val scripted: ArrayDeque<AiResult> = ArrayDeque()
) : CapriAiClient {

    /** Peticiones capturadas, en orden. */
    val requests = mutableListOf<AiRequest>()

    /** Resultado cuando no quedan respuestas guionizadas. */
    var defaultResult: AiResult = AiResult.InvalidResponse

    /** Añade un resultado a la cola de respuestas. */
    fun enqueue(result: AiResult) {
        scripted.addLast(result)
    }

    override fun ask(request: AiRequest): AiResult {
        requests.add(request)
        return if (scripted.isNotEmpty()) {
            scripted.removeFirst()
        } else {
            defaultResult
        }
    }
}
