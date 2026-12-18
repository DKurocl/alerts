package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import ua.olex.alerts.sources.FusedTarget
import ua.olex.alerts.sources.MonitorChannel
import ua.olex.alerts.sources.SourceKind
import ua.olex.alerts.sources.confidence
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPOutputStream
import java.time.Instant

private fun resource(name: String): String = checkNotNull(Home::class.java.getResource("/$name")) { "Missing $name" }.readText()

internal fun monitorChannels(): List<MonitorChannel> = resource("monitor-channels.txt").lines().map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .map { line -> line.split(Regex("\\s+")).let { MonitorChannel(it[0], SourceKind.valueOf(it[1]), it.drop(2).toSet()) } }

/**
 * The targets of the last 24 hours, one picture a minute, for the map replay: targets-day.json.gz beside targets.json. A restart (a deploy,
 * a reboot) reads the file back, so the day goes on; each picture holds kind, coordinates, count, confidence, heading and place name.
 */
internal class ReplayRecord(private val file: File, now: Instant = Instant.now()) {
    private val frames = java.util.ArrayDeque<Pair<Long, JsonArray>>()

    init {
        try {
            if (file.isFile) {
                val root = com.google.gson.JsonParser.parseString(java.util.zip.GZIPInputStream(file.inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }).asJsonObject
                if (root.get("version").asInt in 1..2) for (frame in root.getAsJsonArray("frames")) {
                    val at = frame.asJsonArray[0].asLong
                    if (now.toEpochMilli() - at in 0..86_400_000L) frames.addLast(at to frame.asJsonArray[1].asJsonArray)
                }
            }
        } catch (e: Exception) {
            frames.clear()
            System.err.println("targets-day.json.gz unreadable, the day starts again: " + e.javaClass.simpleName)
        }
    }

    val size get() = frames.size

    fun recordPublic(now: Instant, targets: JsonArray) {
        val previous = frames.peekLast()?.first
        if (previous != null && now.toEpochMilli() - previous < 60_000L) return
        val entries = JsonArray()
        for (item in targets) {
            val t = item.asJsonObject
            entries.add(JsonArray().apply {
                add(t.get("type")); add(t.get("lat")); add(t.get("lon"))
                add(t.get("count")); add(t.get("confidence")); add(t.get("heading")); add(t.get("place"))
                add(when {
                    t.get("advisory").asBoolean -> "advisory"
                    t.get("approaching").asBoolean -> "toward"
                    t.get("region").asBoolean -> "region"
                    else -> "place"
                })
                add(false)
                add("NEPTUN")
            })
        }
        append(now, entries, 2)
    }

    fun record(now: Instant, targets: List<FusedTarget>) {
        append(now, JsonArray().apply {
            for (t in targets) add(JsonArray().apply {
                add(t.type.name); add(Math.round(t.lat * 1000) / 1000.0); add(Math.round(t.lon * 1000) / 1000.0)
                add(t.count ?: 1); add(t.confidence().name); add(t.heading?.let { Math.round(it).toInt() } ?: -1); add(t.place)
                // Legacy clients read indices 0..6. Do not lose the reason a record cannot have a pin.
                add(when { t.approaching -> "toward"; t.region -> "region"; else -> "place" })
                add(t.typeGuessed)
            })
        }, 1)
    }

    private fun append(now: Instant, entries: JsonArray, version: Int) {
        frames.addLast(now.toEpochMilli() to entries)
        while (frames.isNotEmpty() && now.toEpochMilli() - frames.first().first > 86_400_000L) frames.removeFirst()
        val root = JsonObject()
        root.addProperty("version", version)
        if (version == 2) root.addProperty("provider", "NEPTUN")
        root.add("frames", JsonArray().apply { for ((at, targets) in frames) add(JsonArray().apply { add(at); add(targets) }) })
        val temp = File(file.parentFile, "." + file.name + ".tmp")
        GZIPOutputStream(temp.outputStream()).use { it.write(root.toString().toByteArray()) }
        temp.setReadable(true, false)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

internal fun json(targets: List<FusedTarget>, channels: Int, answering: Int, now: Instant): String {
    val root = JsonObject()
    root.addProperty("version", 1)
    root.addProperty("generated", now.toEpochMilli())
    root.addProperty("channels", channels)
    root.addProperty("answering", answering)
    val list = JsonArray()
    for (t in targets) list.add(JsonObject().apply {
        addProperty("id", t.id)
        addProperty("type", t.type.name)
        addProperty("guessed", t.typeGuessed)
        t.count?.let { addProperty("count", it) }
        addProperty("lat", Math.round(t.lat * 10_000) / 10_000.0)
        addProperty("lon", Math.round(t.lon * 10_000) / 10_000.0)
        addProperty("place", t.place)
        addProperty("approaching", t.approaching)
        addProperty("region", t.region)
        t.oblast?.let { addProperty("oblast", it) }
        t.heading?.let { addProperty("heading", Math.round(it).toInt()) }
        t.destination?.let { d -> if (d.lat != null && d.lon != null) add("to", JsonObject().apply { addProperty("name", d.name); addProperty("lat", d.lat); addProperty("lon", d.lon) }) }
        addProperty("first", t.firstSeen.toEpochMilli())
        addProperty("updated", t.updated.toEpochMilli())
        addProperty("confidence", t.confidence().name)
        addProperty("official", t.official)
        add("sources", JsonArray().apply { t.sources.forEach { add(it) } })
        add("trail", JsonArray().apply { t.trail.forEach { (lat, lon, at) -> add(JsonArray().apply { add(lat); add(lon); add(at.toEpochMilli()) }) } })
    })
    root.add("targets", list)
    return root.toString()
}
