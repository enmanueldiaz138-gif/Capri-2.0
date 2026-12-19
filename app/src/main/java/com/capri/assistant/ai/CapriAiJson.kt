package com.capri.assistant.ai

/**
 * Códec JSON mínimo y estricto para el contrato del puente
 * (Cloudflare Worker), sin dependencias externas.
 *
 * Motivación: la app no incluye ninguna librería JSON y este
 * contrato tiene un esquema fijo y pequeño (tres campos en la
 * petición; `reply`/`model`/`origin` en la respuesta). Un códec
 * propio, auditable y cubierto por pruebas evita añadir
 * dependencias al APK.
 *
 * Política FAIL-CLOSED: cualquier entrada que no cumpla el
 * esquema devuelve `null` (el cliente la traduce a
 * [AiResult.InvalidResponse]); nunca se lanzan excepciones por
 * datos malformados del servidor.
 */
internal object CapriAiJson {

    /**
     * Respuesta del Worker: texto, modelo y origen real
     * ("grok" | "fallback").
     */
    data class Reply(
        val reply: String,
        val model: String,
        val origin: String
    )

    /**
     * Codifica la petición del contrato:
     * `{"message": "...", "history": [{"author": "USER"|"CAPRI", "text": "..."}], "context": "..."}`.
     *
     * Según los contratos de Etapa 1: el historial se limita a
     * [MAX_HISTORY_TURNS] turnos (los más recientes) y cada turno
     * se trunca a [MAX_TURN_LENGTH] caracteres antes de enviarse.
     */
    fun encodeRequest(request: AiRequest): String {
        val history = request.history.takeLast(MAX_HISTORY_TURNS)
        val out = StringBuilder()
        out.append("{\"message\":").append(quote(request.message))
        out.append(",\"history\":[")
        history.forEachIndexed { index, turn ->
            if (index > 0) out.append(',')
            out.append("{\"author\":").append(quote(authorOf(turn)))
            out.append(",\"text\":")
                .append(quote(turn.text.take(MAX_TURN_LENGTH)))
                .append('}')
        }
        out.append("],\"context\":").append(quote(request.context))
        out.append('}')
        return out.toString()
    }

    /**
     * Analiza la respuesta del Worker. Devuelve `null` si el JSON
     * está malformado o no cumple el esquema: faltan `reply`,
     * `model` u `origin`, o los tipos no son cadenas, o `model`
     * está vacío o en blanco. El contrato exige los TRES campos
     * (`{"reply","model","origin"}`); no se aceptan respuestas
     * incompletas ni se sustituyen campos por valores por defecto.
     */
    fun parseReply(json: String): Reply? {
        val root = parse(json) as? Map<*, *> ?: return null
        val reply = root["reply"] as? String ?: return null
        val origin = root["origin"] as? String ?: return null
        val model = root["model"] as? String ?: return null
        if (model.isBlank()) return null
        return Reply(reply, model, origin)
    }

    private fun authorOf(turn: AiTurn): String = when (turn.author) {
        AiTurnAuthor.USER -> "USER"
        AiTurnAuthor.CAPRI -> "CAPRI"
    }

    /** Serializa una cadena JSON con escapes completos. */
    fun quote(text: String): String {
        val out = StringBuilder(text.length + 2)
        out.append('"')
        for (ch in text) {
            when {
                ch == '"' -> out.append("\\\"")
                ch == '\\' -> out.append("\\\\")
                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\t' -> out.append("\\t")
                ch.code < 0x20 -> {
                    out.append("\\u")
                    out.append(ch.code.toString(16).padStart(4, '0'))
                }
                else -> out.append(ch)
            }
        }
        out.append('"')
        return out.toString()
    }

    // ---------------------------------------------------------------
    // Analizador estricto (objetos, arreglos, cadenas, números,
    // true/false/null). Sin comentarios, sin comas finales, sin
    // contenido residual tras el valor raíz.
    // ---------------------------------------------------------------

    private const val MAX_DEPTH = 8

    private class JsonParser(private val text: String) {
        private var pos = 0

        fun parseDocument(): Any? {
            val value = parseValue(0) ?: return null
            skipWhitespace()
            return if (pos == text.length) value else null
        }

        private fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) return null
            skipWhitespace()
            if (pos >= text.length) return null
            return when (text[pos]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                in '0'..'9', '-' -> parseNumber()
                else -> null
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?>? {
            pos++ // '{'
            val result = mutableMapOf<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return result
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') return null
                val key = parseString() ?: return null
                skipWhitespace()
                if (peek() != ':') return null
                pos++
                val value = parseValue(depth + 1) ?: return null
                result[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return result
                    }
                    else -> return null
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?>? {
            pos++ // '['
            val result = mutableListOf<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return result
            }
            while (true) {
                val value = parseValue(depth + 1) ?: return null
                result.add(value)
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return result
                    }
                    else -> return null
                }
            }
        }

        private fun parseString(): String? {
            pos++ // '"'
            val out = StringBuilder()
            while (true) {
                if (pos >= text.length) return null
                val ch = text[pos]
                when {
                    ch == '"' -> {
                        pos++
                        return out.toString()
                    }
                    ch == '\\' -> {
                        pos++
                        if (pos >= text.length) return null
                        when (val esc = text[pos]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 >= text.length) return null
                                val hex = text.substring(pos + 1, pos + 5)
                                val code = hex.toIntOrNull(16) ?: return null
                                out.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                        pos++
                    }
                    ch.code < 0x20 -> return null // control crudo: inválido
                    else -> {
                        out.append(ch)
                        pos++
                    }
                }
            }
        }

        private fun parseNumber(): Any? {
            val start = pos
            if (peek() == '-') pos++
            while (pos < text.length && (text[pos].isDigit() || text[pos] in ".eE+-")) {
                pos++
            }
            val raw = text.substring(start, pos)
            return raw.toDoubleOrNull()
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!text.startsWith(literal, pos)) return null
            pos += literal.length
            return value
        }

        private fun peek(): Char = text[pos]

        private fun skipWhitespace() {
            while (pos < text.length && text[pos] in " \t\n\r") pos++
        }
    }

    private fun parse(json: String): Any? = JsonParser(json).parseDocument()
}
