package ua.olex.alerts.sources

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness

class SourceFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

private val strictJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal fun parseJson(body: String): JsonElement = try {
    strictJson.fromJson(body, JsonElement::class.java) ?: throw SourceFormatException("Empty JSON response.")
} catch (error: JsonParseException) {
    throw SourceFormatException("Malformed source JSON.", error)
}

internal fun JsonElement.objectValue(label: String): JsonObject =
    if (isJsonObject) asJsonObject else throw SourceFormatException("$label must be an object.")

internal fun JsonObject.text(key: String): String? {
    val value = get(key) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) throw SourceFormatException("$key must be text.")
    return value.asString
}

internal fun JsonObject.requiredText(key: String): String =
    text(key)?.takeIf(String::isNotBlank) ?: throw SourceFormatException("Missing $key.")

internal fun JsonObject.id(key: String): String? {
    val value = get(key) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive || !value.asString.matches(Regex("[1-9][0-9]*"))) {
        throw SourceFormatException("Invalid $key.")
    }
    return value.asString
}
