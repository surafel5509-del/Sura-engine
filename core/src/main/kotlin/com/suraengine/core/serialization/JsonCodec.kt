package com.suraengine.core.serialization

/**
 * Dependency-free, strict RFC 8259 JSON parser and pretty-printer for SURA Engine.
 * Avoids reflection and ProGuard/R8 serialization issues on Android.
 */
sealed class JsonValue {
    data class JObject(val fields: LinkedHashMap<String, JsonValue> = LinkedHashMap()) : JsonValue() {
        operator fun get(key: String): JsonValue? = fields[key]
        fun put(key: String, value: JsonValue): JObject { fields[key] = value; return this }
        fun put(key: String, value: String?): JObject {
            fields[key] = if (value == null) JNull else JString(value)
            return this
        }
        fun put(key: String, value: Number): JObject { fields[key] = JNumber(value.toDouble()); return this }
        fun put(key: String, value: Boolean): JObject { fields[key] = JBool(value); return this }

        fun string(key: String, default: String = ""): String =
            (fields[key] as? JString)?.value ?: default

        fun nullableString(key: String): String? =
            (fields[key] as? JString)?.value

        fun int(key: String, default: Int = 0): Int =
            (fields[key] as? JNumber)?.value?.toInt() ?: default

        fun long(key: String, default: Long = 0L): Long =
            (fields[key] as? JNumber)?.value?.toLong() ?: default

        fun float(key: String, default: Float = 0f): Float =
            (fields[key] as? JNumber)?.value?.toFloat() ?: default

        fun double(key: String, default: Double = 0.0): Double =
            (fields[key] as? JNumber)?.value ?: default

        fun bool(key: String, default: Boolean = false): Boolean =
            (fields[key] as? JBool)?.value ?: default

        fun obj(key: String): JObject? = fields[key] as? JObject
        fun array(key: String): JArray? = fields[key] as? JArray
    }

    data class JArray(val items: MutableList<JsonValue> = mutableListOf()) : JsonValue() {
        fun add(value: JsonValue): JArray { items.add(value); return this }
        fun add(value: String): JArray { items.add(JString(value)); return this }
        fun add(value: Number): JArray { items.add(JNumber(value.toDouble())); return this }
        fun add(value: Boolean): JArray { items.add(JBool(value)); return this }
    }

    data class JString(val value: String) : JsonValue()
    data class JNumber(val value: Double) : JsonValue()
    data class JBool(val value: Boolean) : JsonValue()
    data object JNull : JsonValue()
}

class JsonParseException(message: String) : IllegalArgumentException(message)

object JsonCodec {
    fun parse(input: String): JsonValue {
        val parser = Parser(input)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isEof()) {
            throw JsonParseException("Unexpected trailing content at index ${parser.pos}")
        }
        return value
    }

    fun parseObject(input: String): JsonValue.JObject {
        return parse(input) as? JsonValue.JObject
            ?: throw JsonParseException("Expected top-level JSON object")
    }

    fun stringify(value: JsonValue, pretty: Boolean = true): String {
        val sb = StringBuilder()
        writeValue(value, sb, pretty, 0)
        return sb.toString()
    }

    private fun writeValue(value: JsonValue, sb: StringBuilder, pretty: Boolean, indent: Int) {
        when (value) {
            is JsonValue.JNull -> sb.append("null")
            is JsonValue.JBool -> sb.append(if (value.value) "true" else "false")
            is JsonValue.JNumber -> {
                val d = value.value
                if (d.isNaN() || d.isInfinite()) {
                    sb.append("0")
                } else if (d == d.toLong().toDouble() && d >= Long.MIN_VALUE / 2 && d <= Long.MAX_VALUE / 2) {
                    sb.append(d.toLong())
                } else {
                    sb.append(d)
                }
            }
            is JsonValue.JString -> writeEscapedString(value.value, sb)
            is JsonValue.JArray -> {
                if (value.items.isEmpty()) {
                    sb.append("[]")
                } else {
                    sb.append('[')
                    for (i in value.items.indices) {
                        if (i > 0) sb.append(',')
                        if (pretty) {
                            sb.append('\n')
                            appendIndent(sb, indent + 2)
                        }
                        writeValue(value.items[i], sb, pretty, indent + 2)
                    }
                    if (pretty) {
                        sb.append('\n')
                        appendIndent(sb, indent)
                    }
                    sb.append(']')
                }
            }
            is JsonValue.JObject -> {
                if (value.fields.isEmpty()) {
                    sb.append("{}")
                } else {
                    sb.append('{')
                    var first = true
                    for ((k, v) in value.fields) {
                        if (!first) sb.append(',')
                        first = false
                        if (pretty) {
                            sb.append('\n')
                            appendIndent(sb, indent + 2)
                        }
                        writeEscapedString(k, sb)
                        sb.append(if (pretty) ": " else ":")
                        writeValue(v, sb, pretty, indent + 2)
                    }
                    if (pretty) {
                        sb.append('\n')
                        appendIndent(sb, indent)
                    }
                    sb.append('}')
                }
            }
        }
    }

    private fun appendIndent(sb: StringBuilder, count: Int) {
        repeat(count) { sb.append(' ') }
    }

    private fun writeEscapedString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val src: String) {
        var pos: Int = 0
            private set

        fun isEof(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(): JsonValue {
            skipWhitespace()
            if (isEof()) throw JsonParseException("Unexpected end of JSON input")
            return when (val c = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonValue.JString(parseString())
                't' -> { expectLiteral("true"); JsonValue.JBool(true) }
                'f' -> { expectLiteral("false"); JsonValue.JBool(false) }
                'n' -> { expectLiteral("null"); JsonValue.JNull }
                '-', in '0'..'9' -> JsonValue.JNumber(parseNumber())
                else -> throw JsonParseException("Unexpected character '$c' at index $pos")
            }
        }

        private fun parseObject(): JsonValue.JObject {
            pos++ // '{'
            val obj = JsonValue.JObject()
            skipWhitespace()
            if (!isEof() && src[pos] == '}') {
                pos++
                return obj
            }
            while (true) {
                skipWhitespace()
                if (isEof() || src[pos] != '"') {
                    throw JsonParseException("Expected string key at index $pos")
                }
                val key = parseString()
                skipWhitespace()
                if (isEof() || src[pos] != ':') {
                    throw JsonParseException("Expected ':' after key '$key' at index $pos")
                }
                pos++
                val value = parseValue()
                obj.fields[key] = value
                skipWhitespace()
                if (isEof()) throw JsonParseException("Unterminated JSON object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return obj }
                    else -> throw JsonParseException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(): JsonValue.JArray {
            pos++ // '['
            val arr = JsonValue.JArray()
            skipWhitespace()
            if (!isEof() && src[pos] == ']') {
                pos++
                return arr
            }
            while (true) {
                arr.items.add(parseValue())
                skipWhitespace()
                if (isEof()) throw JsonParseException("Unterminated JSON array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return arr }
                    else -> throw JsonParseException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw JsonParseException("Unterminated escape sequence")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw JsonParseException("Invalid unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException("Invalid escape '\\$esc' at index $pos")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw JsonParseException("Unterminated string literal")
        }

        private fun parseNumber(): Double {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (pos < src.length && src[pos] == '.') {
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return token.toDoubleOrNull()
                ?: throw JsonParseException("Invalid JSON number '$token' at index $start")
        }

        private fun expectLiteral(literal: String) {
            if (!src.startsWith(literal, pos)) {
                throw JsonParseException("Expected '$literal' at index $pos")
            }
            pos += literal.length
        }
    }
}
