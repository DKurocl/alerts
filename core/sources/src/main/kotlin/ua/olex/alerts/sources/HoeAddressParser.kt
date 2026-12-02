package ua.olex.alerts.sources

import ua.olex.alerts.model.QueueId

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

    fun parseHouses(body: String): List<String> {
        val json = parseJson(body)
        if (!json.isJsonArray) throw SourceFormatException("Expected a house list.")
        return json.asJsonArray.map { it.asString }
    }

    /** The subqueues in the first notice of the answer, which is the one about hourly outages. */
    fun parseQueues(body: String): AddressQueues {
        val notice = Regex("""підчерг[иі]:\s*<strong>([^<]*)</strong>""").find(body)
            ?: throw SourceFormatException("The answer has no subqueue.")
        val queues = notice.groupValues[1].split(',').mapNotNull { QueueId.parse(it) }.distinct()
        if (queues.isEmpty()) throw SourceFormatException("The answer has no subqueue.")
        return AddressQueues(queues)
    }
}
