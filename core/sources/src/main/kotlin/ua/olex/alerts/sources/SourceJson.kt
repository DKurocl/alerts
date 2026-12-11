package ua.olex.alerts.sources

class SourceFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

internal fun parseJson(body: String): JsonElement =
    if (body.isBlank()) throw SourceFormatException("Empty JSON response.") else JsonReader(body).document()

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
