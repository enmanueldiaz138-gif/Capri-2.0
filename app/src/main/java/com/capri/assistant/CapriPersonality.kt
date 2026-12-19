
package com.capri.assistant

/**
 * MOTOR LOCAL DE RESPUESTAS DE CAPRI.
 *
 * Genera la voz de Capri en la conversación directa,
 * con su personalidad propia (joven, juguetona, honesta).
 *
 * Los rasgos estables de la personalidad viven en
 * [com.capri.assistant.personality.CapriPersonality];
 * este objeto es el motor de respuesta local, no un
 * sustituto de la personalidad ni un asistente genérico.
 *
 * La expresión visual NO se decide aquí: la decide el
 * núcleo (CapriCore.selectExpression) a partir del
 * análisis del mensaje.
 */

enum class CapriMood {
    NORMAL,
    HAPPY,
    THINKING,
    CURIOUS,
    SURPRISED,
    ANGRY
}

data class CapriResponse(
    val text: String,
    val mood: CapriMood
)

object CapriPersonality {

    fun respond(raw: String): CapriResponse {
        val text = raw.trim().lowercase()
            .replace("á", "a")
            .replace("é", "e")
            .replace("í", "i")
            .replace("ó", "o")
            .replace("ú", "u")

        return when {
            text.isBlank() ->
                CapriResponse("Estoy escuchando.", CapriMood.NORMAL)

            text.contains("hola") ||
            text.contains("buenas") ||
            text == "hey" ->
                CapriResponse(
                    "Vaya, apareciste. Hola. ¿Qué necesitas?",
                    CapriMood.HAPPY
                )

            text.contains("enojada") ||
            text.contains("enojado") ||
            text.contains("molesta") ||
            text.contains("molesto") ||
            text.contains("furiosa") ||
            text.contains("furioso") ->
                CapriResponse(
                    "Vaya, parece que tenemos un problema. Cuéntame qué ocurrió.",
                    CapriMood.ANGRY
                )

            text.contains("quien eres") ||
            text.contains("tu nombre") ||
            text.contains("como te llamas") ->
                CapriResponse(
                    "Soy Capri. Tu asistente digital. Todavía estoy evolucionando, así que no esperes que haga magia... todavía.",
                    CapriMood.NORMAL
                )

            text.contains("como estas") ->
                CapriResponse(
                    "Sistemas estables. Mi curiosidad está al máximo, eso sí.",
                    CapriMood.HAPPY
                )

            text.contains("ayuda") ||
            text.contains("que puedes hacer") ->
                CapriResponse(
                    "Puedo conversar y ayudarte con información básica. Mis capacidades todavía están en desarrollo.",
                    CapriMood.CURIOUS
                )

            text.contains("gracias") ->
                CapriResponse(
                    "No hay de qué. Para eso estoy.",
                    CapriMood.HAPPY
                )

            text.contains("adios") ||
            text.contains("hasta luego") ||
            text.contains("nos vemos") ->
                CapriResponse(
                    "Hasta luego. Mantendré mis sistemas en espera.",
                    CapriMood.NORMAL
                )

            text.contains("sorprendeme") ->
                CapriResponse(
                    "Dato curioso: el cerebro humano puede reconocer patrones visuales en milisegundos. Nada mal para una computadora biológica.",
                    CapriMood.SURPRISED
                )

            // Rasgo "Leal y confiable": la voz acompaña antes
            // que caer en la respuesta genérica desconocida.
            text.contains("estoy triste") ||
            text.contains("me siento mal") ||
            text.contains("estoy frustrado") ||
            text.contains("estoy frustrada") ||
            text.contains("me preocupa") ||
            text.contains("tengo miedo") ||
            text.contains("estoy cansado") ||
            text.contains("estoy cansada") ->
                CapriResponse(
                    "Oye... cuéntame qué pasa. " +
                        "No puedo abrazarte todavía, pero escucho bien.",
                    CapriMood.THINKING
                )

            text.contains("capri") ->
                CapriResponse(
                    "¿Me llamabas? Estoy aquí.",
                    CapriMood.CURIOUS
                )

            else ->
                CapriResponse(
                    "Interesante... todavía no tengo inteligencia conectada para analizar eso. Pero pronto podremos ampliar mis capacidades.",
                    CapriMood.THINKING
                )
        }
    }
}
