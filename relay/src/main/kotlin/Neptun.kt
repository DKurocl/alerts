package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import ua.olex.alerts.model.ThreatType
import java.net.URI
import java.time.Duration
import java.time.Instant
import javax.net.ssl.HttpsURLConnection

// https://neptun.in.ua/developers and https://neptun.in.ua/api-terms
// The terms ask for a visible link next to the data and REST reads no more often than every 5 seconds. They allow
// commercial and non-commercial use and say nothing against combining the data with other sources.
// Records with areaOnly are never drawn as points, and their motion is never extrapolated (developers page).
internal object Neptun {
    private const val LIMIT = 2 * 1024 * 1024

    fun fetch(): JsonObject = snapshot(fetchBody(), Instant.now())

    fun fetchBody(): String {
        val connection = URI.create("https://neptun.in.ua/api/v1/threats").toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 6000
            connection.readTimeout = 10000
            connection.setRequestProperty("User-Agent", "Alerts public map/1.0")
            connection.setRequestProperty("Accept", "application/json")
            check(connection.responseCode == 200) { "NEPTUN HTTP ${connection.responseCode}" }
            val bytes = connection.inputStream.use { it.readNBytes(LIMIT + 1) }
            require(bytes.size <= LIMIT)
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    private fun JsonObject.text(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString?.trim()?.ifBlank { null }
    private fun JsonObject.flag(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asBoolean == true

    /** One NEPTUN track with a reported point, as a report for the relay's own tracker. */
    internal class Track(
        val key: String, val type: ThreatType?, val lat: Double, val lon: Double, val at: Instant,
        val heading: Double?, val speedKmh: Double?, val count: Int?, val place: String,
    )

    /** What one snapshot gives the tracker: tracks with points, region-only rows as the feed writes them, and every active track id. */
    internal class Read(val time: Instant, val tracks: List<Track>, val areas: List<JsonObject>, val active: Set<String>)

    private fun typeOf(name: String?): ThreatType? = when (name) {
        "uav" -> ThreatType.DRONE
        "jet", "jet_uav", "uav_jet" -> ThreatType.JET_DRONE
        "recon" -> ThreatType.RECON
        "fpv" -> ThreatType.FPV
        "missile" -> ThreatType.MISSILE
        "ballistic" -> ThreatType.BALLISTIC
        "kab" -> ThreatType.BOMB
        "mig31k", "aircraft" -> ThreatType.AIRCRAFT
        else -> null
    }

    private fun JsonObject.time(key: String): Instant? = text(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }

    /**
     * Reads a snapshot for the tracker. A point is the place NEPTUN confirmed at confirmedAt (its dead-reckoning anchor), with the measured
     * velocity when it gives one. Region-only rows, advisories and destinations keep no point and no extrapolated motion.
     */
    internal fun read(body: String, now: Instant): Read {
        val input = JsonParser.parseString(body).asJsonObject
        val time = Instant.parse(input.get("serverTime").asString)
        require(Duration.between(time, now).seconds in -30..90)
        val newest = linkedMapOf<String, JsonObject>()
        for (element in input.getAsJsonArray("threats")) {
            val item = element.asJsonObject
            val id = item.text("id")?.takeIf { it.length <= 180 } ?: continue
            if (item.text("status") != "active") continue
            val updated = item.time("updatedAt") ?: continue
            if (updated > time.plusSeconds(60)) continue
            val before = newest[id]?.time("updatedAt")
            if (before == null || updated > before) newest[id] = item
        }
        val tracks = ArrayList<Track>()
        val areas = ArrayList<JsonObject>()
        for ((id, item) in newest) {
            val type = typeOf(item.text("type"))
            val area = item.flag("areaOnly")
            val advisory = item.flag("advisory")
            val destination = !area && !advisory && item.flag("destination")
            val lat = item.text("lat")?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
            val lon = item.text("lon")?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
            val point = !area && !destination && !advisory && lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
            val updated = requireNotNull(item.time("updatedAt"))
            val name = ((if (area) null else item.text("locality") ?: item.text("district")) ?: item.text("region") ?: "Location unspecified").take(160)
            val count = item.text("count")?.toIntOrNull()?.takeIf { it > 0 }
            val velocity = item.get("velocity")?.takeIf { it.isJsonObject }?.asJsonObject
            val speed = velocity?.text("speedKmh")?.toDoubleOrNull()?.takeIf { it in 1.0..1500.0 }
            val bearing = velocity?.text("bearingDeg")?.toDoubleOrNull()?.takeIf { it in 0.0..360.0 }
            val confident = item.text("confidenceLevel") in setOf("medium", "high")
            val heading = item.text("heading")?.toDoubleOrNull()?.takeIf { it in 0.0..360.0 }
            if (point) {
                val anchor = (item.time("confirmedAt") ?: updated).takeIf { it <= time.plusSeconds(60) } ?: updated
                // Measured on live data (2026-12-22): NEPTUN's heading matched each track's own movement within a degree, also
                // where velocity was absent, so a point's heading is used whatever its confidence.
                tracks += Track("neptun:$id", type, requireNotNull(lat), requireNotNull(lon), anchor,
                    bearing ?: heading, speed, count, name)
            } else areas += JsonObject().apply {
                addProperty("id", "neptun:$id")
                addProperty("type", (type ?: ThreatType.UNCLASSIFIED).name)
                addProperty("guessed", type == null)
                addProperty("place", name)
                addProperty("updated", updated.toEpochMilli())
                addProperty("first", updated.toEpochMilli())
                addProperty("approaching", destination)
                addProperty("advisory", advisory)
                addProperty("region", true)
                // A course toward a place is not a position there.
                if (destination && confident) heading?.let { addProperty("heading", it) }
                count?.let { addProperty("count", it) }
                addProperty("confidence", "LOW")
                addProperty("official", false)
                add("sources", JsonArray().apply { add("NEPTUN") })
                add("trail", JsonArray())
            }
        }
        return Read(time, tracks, areas, newest.keys.map { "neptun:$it" }.toSet())
    }

    internal fun snapshot(body: String, now: Instant): JsonObject {
        val input = JsonParser.parseString(body).asJsonObject
        val time = Instant.parse(input.get("serverTime").asString)
        require(Duration.between(time, now).seconds in -30..90)
        val rows = linkedMapOf<String, JsonObject>()
        val raw = input.getAsJsonArray("threats")
        for (element in raw) {
            val item = element.asJsonObject
            val id = requireNotNull(item.text("id")).also { require(it.length <= 180) }
            if (item.text("status") != "active") continue
            val updated = Instant.parse(item.get("updatedAt").asString)
            require(updated <= time.plusSeconds(60))
            if ((rows[id]?.get("updated")?.asLong ?: Long.MIN_VALUE) >= updated.toEpochMilli()) continue
            val type = when (item.text("type")) {
                "uav" -> ThreatType.DRONE
                "jet", "jet_uav", "uav_jet" -> ThreatType.JET_DRONE
                "recon" -> ThreatType.RECON
                "fpv" -> ThreatType.FPV
                "missile" -> ThreatType.MISSILE
                "ballistic" -> ThreatType.BALLISTIC
                "kab" -> ThreatType.BOMB
                "mig31k", "aircraft" -> ThreatType.AIRCRAFT
                else -> ThreatType.UNCLASSIFIED
            }
            val area = item.flag("areaOnly")
            val advisory = item.flag("advisory")
            val destination = !area && !advisory && item.flag("destination")
            val lat = item.text("lat")?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
            val lon = item.text("lon")?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
            val point = !area && !destination && !advisory && lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
            val name = (if (area) null else item.text("locality") ?: item.text("district"))
                ?: item.text("region") ?: "Location unspecified"
            rows[id] = JsonObject().apply {
                addProperty("id", "neptun:$id")
                addProperty("type", type.name)
                addProperty("place", name.take(160))
                addProperty("updated", updated.toEpochMilli())
                addProperty("approaching", destination)
                addProperty("advisory", advisory)
                addProperty("region", !point)
                if (point) {
                    addProperty("lat", lat)
                    addProperty("lon", lon)
                }
                // A course toward a place is not a position there. Keep the direction
                // without promoting the destination to a point or a nearby notification.
                if ((point || destination) && item.text("confidenceLevel") in setOf("medium", "high")) {
                    item.text("heading")?.toDoubleOrNull()?.takeIf { it in 0.0..360.0 }?.let { addProperty("heading", it) }
                }
                item.text("count")?.toIntOrNull()?.takeIf { it > 0 }?.let { addProperty("count", it) }
                addProperty("confidence", when {
                    !point || type == ThreatType.UNCLASSIFIED -> "LOW"
                    item.text("confidenceLevel") == "high" -> "HIGH"
                    item.text("confidenceLevel") == "medium" -> "MEDIUM"
                    else -> "LOW"
                })
                add("sources", JsonArray().apply { add("NEPTUN") })
            }
        }
        return JsonObject().apply {
            addProperty("version", 2)
            addProperty("provider", "NEPTUN")
            addProperty("generated", time.toEpochMilli())
            addProperty("channels", 1)
            addProperty("answering", 1)
            add("targets", JsonArray().apply { rows.values.forEach { add(it) } })
        }
    }
}
