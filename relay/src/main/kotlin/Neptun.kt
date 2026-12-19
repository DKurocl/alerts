package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import ua.olex.alerts.model.ThreatType
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import javax.net.ssl.HttpsURLConnection

// https://neptun.in.ua/developers and https://neptun.in.ua/api-terms
// One shared public snapshot. No interpolation, cross-source merging or civil alert changes.
internal object Neptun {
    private const val LIMIT = 2 * 1024 * 1024

    fun fetch(): JsonObject {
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
            return snapshot(bytes.toString(Charsets.UTF_8), Instant.now())
        } finally {
            connection.disconnect()
        }
    }

    private fun JsonObject.text(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString?.trim()?.ifBlank { null }
    private fun JsonObject.flag(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asBoolean == true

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

internal fun collectTargets(output: File, probe: Boolean) {
    if (probe) {
        val feed = Neptun.fetch()
        val decoded = ua.olex.alerts.sources.RelayTargets.parse(feed.toString())
        check(decoded.threats.size == feed.getAsJsonArray("targets").size())
        println("NEPTUN snapshot and app schema verified")
        return
    }
    OutageWatch(File(output.parentFile, "outages.json")).start()
    val archive = ReplayRecord(File(output.parentFile, "targets-day.json.gz"))
    var delay = 5000L
    var previous = runCatching {
        val old = JsonParser.parseString(output.readText()).asJsonObject
        if (old.get("version").asInt == 2) old.get("generated").asLong else 0L
    }.getOrDefault(0L)
    while (true) {
        try {
            val feed = Neptun.fetch()
            val time = feed.get("generated").asLong
            if (time > previous) {
                val temp = File(output.parentFile, "." + output.name + ".tmp")
                temp.writeText(feed.toString())
                Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                previous = time
                archive.recordPublic(Instant.ofEpochMilli(time), feed.getAsJsonArray("targets"))
            }
            delay = 5000L
        } catch (error: Exception) {
            // A failed read must never advance the public timestamp or create a false empty frame.
            System.err.println("NEPTUN update failed: " + error.javaClass.simpleName)
            delay = (delay * 2).coerceAtMost(60000L)
        }
        Thread.sleep(delay)
    }
}
