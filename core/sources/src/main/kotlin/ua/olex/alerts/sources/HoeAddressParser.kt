package ua.olex.alerts.sources

data class AddressOption(val id: String, val label: String)

object HoeAddressParser {
    fun parseOptions(body: String): List<AddressOption> {
        val json = parseJson(body)
        if (!json.isJsonArray) throw SourceFormatException("Expected an address options array.")
        return json.asJsonArray.map { entry ->
            val option = entry.objectValue("Address option")
            AddressOption(
                option.id("id") ?: throw SourceFormatException("Missing address option id."),
                option.requiredText("text"),
            )
        }
    }
}
