package ua.olex.alerts.sources

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import ua.olex.alerts.model.Confidence
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.RelayReport
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import java.time.Instant

/** The relay's picture of the targets: when it was made, how many of its channels answer, and the targets as the map takes them. */
class RelayTargetFeed(val generated: Instant, val channels: Int, val answering: Int, val threats: List<Threat>)

/**
 * Reads targets.json, which the relay writes from the monitoring channels (relay/Targets.kt), into the same [Threat]s the Air Force channel
 * gives, so the map keeps one set of rules for what it shows. A target only heading somewhere is a point the target heads to; one at a place
 * may name where it heads next; one the channels placed only in an oblast has no coordinates, only the oblast.
 */
object RelayTargets {
    const val URL = "https://92.5.67.232/civil/targets.json"

    fun parse(text: String): RelayTargetFeed {
        val root = JsonParser.parseString(text).asJsonObject
        require(root.get("version").asInt == 1) { "Unknown targets version" }
        val threats = root.getAsJsonArray("targets").mapNotNull { element ->
            val o = element.asJsonObject
            val type = runCatching { ThreatType.valueOf(o.get("type").asString) }.getOrNull() ?: return@mapNotNull null
            val lat = o.get("lat").asDouble; val lon = o.get("lon").asDouble
            val place = o.string("place") ?: ""
            val approaching = o.get("approaching")?.asBoolean == true
            val oblast = o.string("oblast")
            val region = o.get("region")?.asBoolean == true && oblast != null
            val role = if (approaching) PointRole.TO else PointRole.AT
            val here = if (region) ThreatPoint(place, null, null, oblast, false, role = role) else ThreatPoint(place, lon, lat, null, false, role = role)
            val to = o.getAsJsonObject("to")?.let { d -> ThreatPoint(d.get("name").asString, d.get("lon").asDouble, d.get("lat").asDouble, null, false, role = PointRole.TO) }
            val trail = o.getAsJsonArray("trail")?.map { p -> p.asJsonArray.let { it[1].asDouble to it[0].asDouble } }.orEmpty()
            val confidence = when (o.string("confidence")) { "HIGH" -> Confidence.CONFIRMED; "MEDIUM" -> Confidence.LIKELY; else -> Confidence.UNVERIFIED }
            Threat("relay:" + o.get("id").asString, Instant.ofEpochMilli(o.get("updated").asLong), type, listOfNotNull(here, to.takeIf { !approaching }), "",
                o.get("heading")?.takeIf { !it.isJsonNull }?.asDouble,
                RelayReport(o.get("count")?.takeIf { !it.isJsonNull }?.asInt, o.getAsJsonArray("sources").map { it.asString }, confidence,
                    o.get("official")?.asBoolean == true, Instant.ofEpochMilli(o.get("first").asLong), o.get("guessed")?.asBoolean == true, trail))
        }
        return RelayTargetFeed(Instant.ofEpochMilli(root.get("generated").asLong), root.get("channels").asInt, root.get("answering").asInt, threats)
    }

    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { !it.isJsonNull }?.asString
}
