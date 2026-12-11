package ua.olex.alerts.sources

/**
 * A strict JSON reader and writer (RFC 8259) for the sources' small documents, in the shape of the Gson tree it replaced
 * (JsonTest checks it against Gson). A value of the wrong kind throws SourceFormatException, so a bad file or answer is
 * reported as one and never escapes as a crash.
 */
internal sealed class JsonElement {
    open val isJsonObject: Boolean get() = false
    open val isJsonArray: Boolean get() = false
    open val isJsonPrimitive: Boolean get() = false
    open val isJsonNull: Boolean get() = false
    open val asJsonObject: JsonObject get() = throw SourceFormatException("Expected an object.")
    open val asJsonArray: JsonArray get() = throw SourceFormatException("Expected a list.")
    open val asJsonPrimitive: JsonPrimitive get() = throw SourceFormatException("Expected a value.")
    open val asString: String get() = throw SourceFormatException("Expected text.")
    open val asInt: Int get() = asJsonPrimitive.asInt
    open val asLong: Long get() = asJsonPrimitive.asLong
    open val asDouble: Double get() = asJsonPrimitive.asDouble
    open val asBoolean: Boolean get() = asJsonPrimitive.asBoolean

    final override fun toString(): String = StringBuilder().also(::write).toString()
    internal abstract fun write(out: StringBuilder)
}

internal object JsonNull : JsonElement() {
    override val isJsonNull get() = true
    override fun write(out: StringBuilder) { out.append("null") }
}

internal class JsonPrimitive private constructor(private val text: String?, private val number: String?, private val bool: Boolean?) : JsonElement() {
    constructor(value: String) : this(value, null, null)
    constructor(value: Number) : this(null, value.toString(), null)
    constructor(value: Boolean) : this(null, null, value)
    internal companion object { fun number(literal: String) = JsonPrimitive(null, literal, null) }

    val isString get() = text != null
    val isNumber get() = number != null
    val isBoolean get() = bool != null
    override val isJsonPrimitive get() = true
    override val asJsonPrimitive get() = this
    override val asString: String get() = text ?: number ?: bool.toString()
    override val asBoolean: Boolean get() = bool ?: asString.equals("true", ignoreCase = true)
    override val asDouble: Double get() = asString.toDoubleOrNull() ?: throw SourceFormatException("Expected a number.")
    override val asLong: Long get() = asString.let { it.toLongOrNull() ?: decimal(it).toLong() }
    override val asInt: Int get() = asString.let { it.toIntOrNull() ?: decimal(it).toInt() }
    private fun decimal(value: String) = value.toBigDecimalOrNull() ?: throw SourceFormatException("Expected a number.")

    override fun write(out: StringBuilder) {
        when {
            text != null -> quote(out, text)
            else -> out.append(number ?: bool.toString())
        }
    }
}

internal class JsonArray : JsonElement(), Iterable<JsonElement> {
    private val items = ArrayList<JsonElement>()
    override val isJsonArray get() = true
    override val asJsonArray get() = this
    fun size() = items.size
    operator fun get(index: Int): JsonElement = items.getOrNull(index) ?: throw SourceFormatException("The list has no item $index.")
    override fun iterator(): Iterator<JsonElement> = items.iterator()
    fun add(value: JsonElement) { items += value }
    fun add(value: String) { items += JsonPrimitive(value) }
    fun add(value: Number) { items += JsonPrimitive(value) }

    override fun write(out: StringBuilder) {
        out.append('[')
        items.forEachIndexed { i, item -> if (i > 0) out.append(','); item.write(out) }
        out.append(']')
    }
}

internal class JsonObject : JsonElement() {
    private val members = LinkedHashMap<String, JsonElement>()
    override val isJsonObject get() = true
    override val asJsonObject get() = this
    operator fun get(key: String): JsonElement? = members[key]
    /** A member that must be there. */
    fun req(key: String): JsonElement = members[key] ?: throw SourceFormatException("Missing $key.")
    fun reqArray(key: String): JsonArray = getAsJsonArray(key) ?: throw SourceFormatException("Missing $key.")
    fun size() = members.size
    fun entrySet(): Set<Map.Entry<String, JsonElement>> = members.entries
    fun getAsJsonArray(key: String): JsonArray? = members[key]?.let { it as? JsonArray ?: throw SourceFormatException("$key must be a list.") }
    fun getAsJsonObject(key: String): JsonObject? = members[key]?.let { it as? JsonObject ?: throw SourceFormatException("$key must be an object.") }
    fun add(key: String, value: JsonElement) { members[key] = value }
    fun addProperty(key: String, value: String) { members[key] = JsonPrimitive(value) }
    fun addProperty(key: String, value: Number) { members[key] = JsonPrimitive(value) }
    fun addProperty(key: String, value: Boolean) { members[key] = JsonPrimitive(value) }

    override fun write(out: StringBuilder) {
        out.append('{')
        var first = true
        for ((key, value) in members) {
            if (!first) out.append(',')
            first = false
            quote(out, key); out.append(':'); value.write(out)
        }
        out.append('}')
    }
}

private fun quote(out: StringBuilder, text: String) {
    out.append('"')
    for (c in text) when {
        c == '"' -> out.append("\\\"")
        c == '\\' -> out.append("\\\\")
        c == '\n' -> out.append("\\n")
        c == '\r' -> out.append("\\r")
        c == '\t' -> out.append("\\t")
        c < ' ' || c == ' ' || c == ' ' -> out.append("\\u").append(String.format("%04x", c.code))
        else -> out.append(c)
    }
    out.append('"')
}

/** Reads one strict JSON document: no comments, no single quotes, no trailing commas, nothing after the value. */
internal class JsonReader(private val s: String) {
    private var i = 0

    fun document(): JsonElement {
        val value = value(0)
        space()
        if (i != s.length) fail("Unexpected text after the JSON value")
        return value
    }

    private fun fail(what: String): Nothing = throw SourceFormatException("Malformed source JSON: $what at $i.")

    private fun space() { while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++ }

    private fun value(depth: Int): JsonElement {
        if (depth > 256) fail("Nested too deep")
        space()
        if (i >= s.length) fail("Missing value")
        return when (s[i]) {
            '{' -> obj(depth)
            '[' -> arr(depth)
            '"' -> JsonPrimitive(string())
            't' -> word("true", JsonPrimitive(true))
            'f' -> word("false", JsonPrimitive(false))
            'n' -> word("null", JsonNull)
            else -> number()
        }
    }

    private fun obj(depth: Int): JsonObject {
        i++
        val o = JsonObject()
        space()
        if (s.getOrNull(i) == '}') { i++; return o }
        while (true) {
            space()
            if (s.getOrNull(i) != '"') fail("Expected a key")
            val key = string()
            space()
            if (s.getOrNull(i) != ':') fail("Expected ':'")
            i++
            o.add(key, value(depth + 1))
            space()
            when (s.getOrNull(i)) { ',' -> i++; '}' -> { i++; return o }; else -> fail("Expected ',' or '}'") }
        }
    }

    private fun arr(depth: Int): JsonArray {
        i++
        val a = JsonArray()
        space()
        if (s.getOrNull(i) == ']') { i++; return a }
        while (true) {
            a.add(value(depth + 1))
            space()
            when (s.getOrNull(i)) { ',' -> i++; ']' -> { i++; return a }; else -> fail("Expected ',' or ']'") }
        }
    }

    private fun word(text: String, value: JsonElement): JsonElement {
        if (!s.startsWith(text, i)) fail("Unknown word")
        i += text.length
        return value
    }

    private fun number(): JsonElement {
        val start = i
        if (s.getOrNull(i) == '-') i++
        when {
            s.getOrNull(i) == '0' -> i++
            s.getOrNull(i)?.let { it in '1'..'9' } == true -> while (s.getOrNull(i)?.isAsciiDigit() == true) i++
            else -> fail("Expected a value")
        }
        if (s.getOrNull(i) == '.') { i++; digits() }
        if (s.getOrNull(i) == 'e' || s.getOrNull(i) == 'E') {
            i++
            if (s.getOrNull(i) == '+' || s.getOrNull(i) == '-') i++
            digits()
        }
        return JsonPrimitive.number(s.substring(start, i))
    }

    private fun digits() {
        if (s.getOrNull(i)?.isAsciiDigit() != true) fail("Expected a digit")
        while (s.getOrNull(i)?.isAsciiDigit() == true) i++
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'

    private fun string(): String {
        i++
        val out = StringBuilder()
        while (true) {
            if (i >= s.length) fail("Unclosed text")
            val c = s[i++]
            when {
                c == '"' -> return out.toString()
                c < ' ' -> fail("Control character in text")
                c != '\\' -> out.append(c)
                else -> when (s.getOrNull(i++)) {
                    '"' -> out.append('"'); '\\' -> out.append('\\'); '/' -> out.append('/')
                    'b' -> out.append('\b'); 'f' -> out.append('\u000c'); 'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                    'u' -> {
                        val hex = s.substring(i, minOf(i + 4, s.length))
                        if (hex.length != 4 || hex.any { Character.digit(it, 16) < 0 }) fail("Bad \\u escape")
                        out.append(hex.toInt(16).toChar()); i += 4
                    }
                    else -> fail("Bad escape")
                }
            }
        }
    }
}
