package primigenum.blood.keyboard

// Minimal strict JSON parser for pack catalogs and manifests (pure JVM, no Android).
// Supports objects, arrays, strings with escapes, integers as Long and decimals as Double.
internal class JsonParseException(message: String) : Exception(message)

internal object MiniJson {
    private const val MAX_DEPTH = 32

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value(0)
        parser.skipWhitespace()
        if (!parser.atEnd()) throw JsonParseException("contenido extra al final")
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length) {
                when (text[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonParseException("anidamiento excesivo")
            skipWhitespace()
            if (atEnd()) throw JsonParseException("fin inesperado")
            return when (val c = text[pos]) {
                '{' -> obj(depth + 1)
                '[' -> array(depth + 1)
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                '-', in '0'..'9' -> number()
                else -> throw JsonParseException("caracter inesperado '$c' en posicion $pos")
            }
        }

        private fun literal(token: String, result: Any?): Any? {
            if (!text.startsWith(token, pos)) throw JsonParseException("literal invalido en posicion $pos")
            pos += token.length
            return result
        }

        private fun obj(depth: Int): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return result
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw JsonParseException("clave de objeto invalida en posicion $pos")
                val key = string()
                skipWhitespace()
                expect(':')
                val value = value(depth)
                if (result.containsKey(key)) throw JsonParseException("clave duplicada '$key'")
                result[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return result
                    }
                    else -> throw JsonParseException("se esperaba ',' o '}' en posicion $pos")
                }
            }
        }

        private fun array(depth: Int): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return result
            }
            while (true) {
                result.add(value(depth))
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return result
                    }
                    else -> throw JsonParseException("se esperaba ',' o ']' en posicion $pos")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonParseException("cadena sin cerrar")
                val c = text[pos++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (atEnd()) throw JsonParseException("escape sin terminar")
                        when (val e = text[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) throw JsonParseException("escape unicode truncado")
                                var code = 0
                                for (i in 0 until 4) {
                                    val d = text[pos++].digitToIntOrNull(16)
                                        ?: throw JsonParseException("escape unicode invalido")
                                    code = code * 16 + d
                                }
                                out.append(code.toChar())
                            }
                            else -> throw JsonParseException("escape invalido '\\$e'")
                        }
                    }
                    c.code < 0x20 -> throw JsonParseException("caracter de control sin escapar")
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = pos
            if (peek() == '-') pos++
            if (atEnd()) throw JsonParseException("numero incompleto")
            when {
                peek() == '0' -> {
                    pos++
                    if (!atEnd() && peek() in '0'..'9') throw JsonParseException("cero inicial en numero")
                }
                peek() in '1'..'9' -> {
                    pos++
                    while (!atEnd() && peek() in '0'..'9') pos++
                }
                else -> throw JsonParseException("numero invalido en posicion $pos")
            }
            var floating = false
            if (!atEnd() && peek() == '.') {
                floating = true
                pos++
                if (atEnd() || peek() !in '0'..'9') throw JsonParseException("fraccion invalida")
                while (!atEnd() && peek() in '0'..'9') pos++
            }
            if (!atEnd() && (peek() == 'e' || peek() == 'E')) {
                floating = true
                pos++
                if (!atEnd() && (peek() == '+' || peek() == '-')) pos++
                if (atEnd() || peek() !in '0'..'9') throw JsonParseException("exponente invalido")
                while (!atEnd() && peek() in '0'..'9') pos++
            }
            val token = text.substring(start, pos)
            if (!floating) {
                return token.toLongOrNull() ?: throw JsonParseException("entero fuera de rango")
            }
            val d = token.toDoubleOrNull() ?: throw JsonParseException("decimal invalido")
            if (d.isNaN() || d.isInfinite()) throw JsonParseException("decimal fuera de rango")
            return d
        }

        private fun peek(): Char = if (atEnd()) '\u0000' else text[pos]

        private fun expect(expected: Char) {
            if (atEnd() || text[pos] != expected) throw JsonParseException("se esperaba '$expected' en posicion $pos")
            pos++
        }
    }
}
