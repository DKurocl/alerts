package ua.olex.alerts.sources

import ua.olex.alerts.model.Confidence
import ua.olex.alerts.model.OblastRoute
import ua.olex.alerts.model.PointRole
import ua.olex.alerts.model.RelayReport
import ua.olex.alerts.model.Threat
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import java.time.Instant

/** The relay's picture of the targets: when it was made, how many of its channels answer, and the targets as the map takes them. */
class RelayTargetFeed(val generated: Instant, val channels: Int, val answering: Int, val threats: List<Threat>, val neptun: Boolean = false)

/**
 * Version 3 carries the relay's own tracks from the monitoring channels and NEPTUN together, with routes and estimated positions.
 * Version 2 carries the NEPTUN publication independently from civil alerts.
 * Version 1 remains readable for recordings and migration tests.
 */
/** The id prefix of the entry that says no targets remain near home: "sky:CLEAR" (the sky is clear) or "sky:CHECK" (a follow-up check). */
const val SKY_PREFIX = "sky:"

object RelayTargets {
    const val URL = "https://92.5.67.232/civil/targets.json"

    fun parse(text: String): RelayTargetFeed {
        val root = parseJson(text).asJsonObject
        val version = root.req("version").asInt
        val fused = version == 3
        // Version 2 is NEPTUN's snapshot alone; version 3 is the relay's own tracks, NEPTUN among their sources while it answers.
        val neptun = (version == 2 || fused) && root.string("provider") == "NEPTUN"
        require(version == 1 || (version == 2 && neptun) || fused) { "Unknown targets version" }
        val threats = root.reqArray("targets").mapNotNull { element ->
            val o = element.asJsonObject
            val type = runCatching { ThreatType.valueOf(o.req("type").asString) }.getOrNull() ?: return@mapNotNull null
            val lat = o.get("lat")?.asDouble?.takeIf { it in -90.0..90.0 }
            val lon = o.get("lon")?.asDouble?.takeIf { it in -180.0..180.0 }
            val advisory = o.get("advisory")?.asBoolean == true
            val place = o.string("place") ?: ""
            val approaching = o.get("approaching")?.asBoolean == true
            val oblast = o.string("oblast")
            val region = o.get("region")?.asBoolean == true || advisory || lat == null || lon == null || (neptun && !fused && approaching)
            val hasDirection = !region || (neptun && approaching && !advisory)
            val role = if (approaching) PointRole.TO else PointRole.AT
            val here = if (region) ThreatPoint(place, null, null, oblast, false, role = role) else ThreatPoint(place, lon, lat, null, false, role = role, oblast = oblast)
            val to = o.getAsJsonObject("to")?.let { d -> ThreatPoint(d.req("name").asString, d.req("lon").asDouble, d.req("lat").asDouble, null, false, role = PointRole.TO) }
            val trail = o.getAsJsonArray("trail")?.map { p -> p.asJsonArray.let { it[1].asDouble to it[0].asDouble } }.orEmpty()
            val estimate = o.getAsJsonArray("est")?.takeIf { !region && it.size() == 2 }
                ?.let { it[1].asDouble to it[0].asDouble }?.takeIf { (x, y) -> x in -180.0..180.0 && y in -90.0..90.0 }
            val toward = to?.let { d -> d.lon?.let { x -> d.lat?.let { y -> x to y } } }
            val confidence = when (o.string("confidence")) { "HIGH" -> Confidence.CONFIRMED; "MEDIUM" -> Confidence.LIKELY; else -> Confidence.UNVERIFIED }
            Threat("relay:" + o.req("id").asString, Instant.ofEpochMilli(o.req("updated").asLong), type, listOfNotNull(here, to.takeIf { !approaching }), "",
                o.get("heading")?.takeIf { !it.isJsonNull && hasDirection }?.asDouble?.takeIf { it in 0.0..360.0 },
                RelayReport(o.get("count")?.takeIf { !it.isJsonNull }?.asInt, o.reqArray("sources").map { it.asString }, confidence,
                    o.get("official")?.asBoolean == true, Instant.ofEpochMilli((o.get("first") ?: o.req("updated")).asLong), o.get("guessed")?.asBoolean == true, trail, advisory, estimate, fused, toward,
                    // An unknown word from a newer relay is no word at all.
                    o.string("route")?.takeIf { fused }?.let { word -> OblastRoute.entries.firstOrNull { it.name == word } }))
        }
        // A home channel's word that no targets remain near home travels with the targets as one entry with no place ([SKY_PREFIX]).
        val sky = root.getAsJsonObject("sky")?.takeIf { fused }?.let { o ->
            val level = o.string("level")?.takeIf { it == "CLEAR" || it == "CHECK" } ?: return@let null
            Threat(SKY_PREFIX + level, Instant.ofEpochMilli(o.req("since").asLong), ThreatType.UNCLASSIFIED, emptyList(), o.string("source") ?: "")
        }
        return RelayTargetFeed(Instant.ofEpochMilli(root.req("generated").asLong), root.req("channels").asInt, root.req("answering").asInt,
            threats + listOfNotNull(sky), neptun)
    }

    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { !it.isJsonNull }?.asString
}
