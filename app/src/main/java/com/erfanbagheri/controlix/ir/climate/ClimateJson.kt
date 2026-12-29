package com.erfanbagheri.controlix.ir.climate

/**
 * Minimal JSON reader for the bundled irlingo definitions and test fixture.
 * The app ships no JSON dependency, so this follows the same hand-rolled
 * approach as BackupCodec, with numbers kept as Double for dutycycle and
 * checksum constants.
 */
internal sealed interface JsonValue {
    data class Str(val value: String) : JsonValue
    data class Num(val value: Double) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data class Arr(val values: List<JsonValue>) : JsonValue
    data class Obj(val values: Map<String, JsonValue>) : JsonValue
    data object Null : JsonValue
}

internal class JsonReader(private val src: String) {
    private var i = 0

    fun parseValue(): JsonValue {
        val v = value()
        skip()
        if (i != src.length) fail("Trailing content")
        return v
    }

    private fun value(): JsonValue {
        skip()
        if (i >= src.length) fail("Unexpected end of input")
        return when (src[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> JsonValue.Str(string())
            't' -> literal("true", JsonValue.Bool(true))
            'f' -> literal("false", JsonValue.Bool(false))
            'n' -> literal("null", JsonValue.Null)
            else -> number()
        }
    }

    private fun obj(): JsonValue.Obj {
        expect('{')
        val out = LinkedHashMap<String, JsonValue>()
        skip()
        if (peek() == '}') {
            i++
            return JsonValue.Obj(out)
        }
        while (true) {
            skip()
            val key = string()
            skip()
            expect(':')
            if (out.put(key, value()) != null) fail("Duplicate key")
            skip()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    return JsonValue.Obj(out)
                }
                else -> fail("Expected , or }")
            }
        }
    }

    private fun arr(): JsonValue.Arr {
        expect('[')
        val out = ArrayList<JsonValue>()
        skip()
        if (peek() == ']') {
            i++
            return JsonValue.Arr(out)
        }
        while (true) {
            out += value()
            skip()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    return JsonValue.Arr(out)
                }
                else -> fail("Expected , or ]")
            }
        }
    }

    private fun string(): String {
        expect('"')
        val out = StringBuilder()
        while (i < src.length) {
            val c = src[i++]
            when {
                c == '"' -> return out.toString()
                c == '\\' -> {
                    if (i >= src.length) fail("Unfinished escape")
                    when (val e = src[i++]) {
                        '"', '\\', '/' -> out.append(e)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> out.append(unicode())
                        else -> fail("Bad escape")
                    }
                }
                c.code < 0x20 -> fail("Unescaped control character")
                else -> out.append(c)
            }
        }
        fail("Unterminated string")
    }

    private fun unicode(): Char {
        if (i + 4 > src.length) fail("Short unicode escape")
        val hex = src.substring(i, i + 4)
        if (!hex.all { it in "0123456789abcdefABCDEF" }) fail("Bad unicode escape")
        i += 4
        return hex.toInt(16).toChar()
    }

    private fun number(): JsonValue.Num {
        skip()
        val start = i
        if (i < src.length && src[i] == '-') i++
        if (i < src.length && src[i] == '0') {
            i++
        } else {
            if (i >= src.length || src[i] !in '1'..'9') fail("Not a number")
            while (i < src.length && src[i] in '0'..'9') i++
        }
        if (i < src.length && src[i] == '.') {
            i++
            if (i >= src.length || src[i] !in '0'..'9') fail("Bad fraction")
            while (i < src.length && src[i] in '0'..'9') i++
        }
        if (i < src.length && (src[i] == 'e' || src[i] == 'E')) {
            i++
            if (i < src.length && (src[i] == '+' || src[i] == '-')) i++
            if (i >= src.length || src[i] !in '0'..'9') fail("Bad exponent")
            while (i < src.length && src[i] in '0'..'9') i++
        }
        val text = src.substring(start, i)
        val d = text.toDoubleOrNull() ?: fail("Bad number")
        if (!d.isFinite()) fail("Number out of range")
        return JsonValue.Num(d)
    }

    private fun literal(text: String, value: JsonValue): JsonValue {
        if (i + text.length > src.length || src.regionMatches(i, text, 0, text.length).not()) {
            fail("Bad literal")
        }
        i += text.length
        return value
    }

    private fun skip() {
        while (i < src.length && src[i] in " \t\r\n") i++
    }

    private fun peek(): Char {
        if (i >= src.length) fail("Unexpected end of input")
        return src[i]
    }

    private fun expect(c: Char) {
        if (peek() != c) fail("Expected $c")
        i++
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException("$message at $i")
}

internal object ClimateJson {
    fun parse(src: String): JsonValue = JsonReader(src).parseValue()
}
