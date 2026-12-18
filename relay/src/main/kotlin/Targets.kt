package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Place
import ua.olex.alerts.sources.FusedTarget
import ua.olex.alerts.sources.MonitorChannel
import ua.olex.alerts.sources.MonitorParser
import ua.olex.alerts.sources.SourceHttpException
import ua.olex.alerts.sources.SourceKind
import ua.olex.alerts.sources.TelegramChannel
import ua.olex.alerts.sources.TgPost
import ua.olex.alerts.sources.Tracker
import ua.olex.alerts.sources.confidence
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPOutputStream
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

private fun resource(name: String): String = checkNotNull(Home::class.java.getResource("/$name")) { "Missing $name" }.readText()

internal fun monitorChannels(): List<MonitorChannel> = resource("monitor-channels.txt").lines().map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .map { line -> line.split(Regex("\\s+")).let { MonitorChannel(it[0], SourceKind.valueOf(it[1]), it.drop(2).toSet()) } }

private fun places(name: String) = Gazetteer(resource(name).lines().filter { it.isNotBlank() }.map(Place::parse))

/** How often a channel is read: the Air Force and the two intelligence channels most often, the aggregators least. */
private fun intervalOf(kind: SourceKind): Long = when (kind) { SourceKind.OFFICIAL, SourceKind.INTEL -> 15; SourceKind.REGIONAL -> 40; SourceKind.AGGREGATOR -> 60 }

/** What the relay knows of one channel: its posts of the last hour and a half, the newest post number, when to read it next. */
private class ChannelState(val channel: MonitorChannel) {
    val reader = TelegramChannel(channel.name)
    val posts = LinkedHashMap<String, TgPost>()
    var newest: Long? = null
    var next: Instant = Instant.now().plusMillis(Random.nextLong(intervalOf(channel.kind) * 1000))
    var failures = 0
    var answered: Instant? = null
}

/**
 * relay targets OUTPUT: reads the monitoring channels of monitor-channels.txt in turn (only the posts after the last one seen), folds every
 * line that places a target into [Tracker], and every five seconds writes what it holds to OUTPUT, a small JSON file nginx serves to the
 * phone. The texts of the posts never leave the relay: only kinds, places, counts and the names of the channels that reported each target.
 */
internal fun collectTargets(output: File, probe: Boolean) {
    val gazetteer = places("places.txt")
    val villages = places("villages.txt")
    val states = monitorChannels().map(::ChannelState)
    val tracker = Tracker(gazetteer)
    val fed = HashSet<String>()
    var written = Instant.EPOCH
    var logged = Instant.now()
    val day = ReplayRecord(File(output.parentFile, "targets-day.json.gz"))
    if (!probe) OutageWatch(File(output.parentFile, "outages.json")).start()
    var pauseUntil = Instant.EPOCH
    var rounds = 0
    while (true) {
        val state = states.minBy { it.next }
        val wait = maxOf(Duration.between(Instant.now(), state.next).toMillis(), Duration.between(Instant.now(), pauseUntil).toMillis())
        if (!probe && wait > 0) Thread.sleep(minOf(wait, 5000))
        if (!probe && Instant.now() < state.next) { written = writeIfDue(output, tracker, states, written); continue }
        try {
            val fresh = state.reader.since(state.newest)
            val now = Instant.now()
            for (post in fresh) state.posts[post.id] = post
            fresh.mapNotNull { it.id.substringAfterLast('/').toLongOrNull() }.maxOrNull()?.let { state.newest = maxOf(state.newest ?: 0, it) }
            state.posts.values.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(90) }
            // The Air Force's all-clears end the targets of their kind.
            if (state.channel.kind == SourceKind.OFFICIAL) ua.olex.alerts.sources.ThreatParser.standDowns(fresh).forEach(tracker::standDown)
            if (fresh.isNotEmpty()) {
                // The whole recent hour again, so a line without a kind takes the kind the channel named a few posts before; only new lines go on.
                MonitorParser.readAll(state.posts.values.toList(), state.channel, gazetteer, villages)
                    .filter { Duration.between(it.at, now) <= Duration.ofMinutes(40) && fed.add(state.channel.name + "/" + it.threat.id) }
                    .forEach(tracker::add)
            }
            state.failures = 0
            state.answered = now
            if (probe) println(state.channel.name + ": " + fresh.size + " posts")
        } catch (e: Exception) {
            state.failures++
            val status = (e as? SourceHttpException)?.status
            // Telegram's 429 holds every channel, not only this one.
            if (status == 429) pauseUntil = Instant.now().plusSeconds((e as SourceHttpException).retryAfterSeconds ?: 60)
            System.err.println(state.channel.name + " unavailable: " + e.javaClass.simpleName + (status?.let { " $it" } ?: ""))
        }
        val backoff = if (state.failures == 0) 0L else minOf(600L, intervalOf(state.channel.kind) * (1L shl minOf(state.failures, 4)))
        state.next = Instant.now().plusSeconds(intervalOf(state.channel.kind) + backoff).plusMillis(Random.nextLong(2000))
        if (fed.size > 50_000) fed.clear()
        written = writeIfDue(output, tracker, states, written)
        if (!probe) day.recordIfDue(tracker, Instant.now())
        // Every ten minutes the journal says how the tracker decided: how many targets it began, how many reports moved one, how many
        // only confirmed a place it had passed (late channels), how many groups it joined.
        if (!probe && Duration.between(logged, Instant.now()) >= Duration.ofMinutes(10)) { logged = Instant.now(); println("tracker " + tracker.stats + " shown " + tracker.snapshot(logged).size) }
        if (probe && ++rounds >= states.size) {
            println(json(tracker.snapshot(Instant.now()), states.size, answering(states, Instant.now()), Instant.now()))
            return
        }
    }
}

/**
 * The targets of the last 24 hours, one picture a minute, for the map replay: targets-day.json.gz beside targets.json. A restart (a deploy,
 * a reboot) reads the file back, so the day goes on; each picture holds kind, coordinates, count, confidence, heading and place name.
 */
internal class ReplayRecord(private val file: File, now: Instant = Instant.now()) {
    private val frames = java.util.ArrayDeque<Pair<Long, JsonArray>>()
    private var last = Instant.EPOCH

    init {
        try {
            if (file.isFile) {
                val root = com.google.gson.JsonParser.parseString(java.util.zip.GZIPInputStream(file.inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }).asJsonObject
                if (root.get("version").asInt == 1) for (frame in root.getAsJsonArray("frames")) {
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

    fun recordIfDue(tracker: Tracker, now: Instant) {
        if (Duration.between(last, now) < Duration.ofSeconds(60)) return
        last = now
        record(now, tracker.snapshot(now))
    }

    fun record(now: Instant, targets: List<FusedTarget>) {
        frames.addLast(now.toEpochMilli() to JsonArray().apply {
            for (t in targets) add(JsonArray().apply {
                add(t.type.name); add(Math.round(t.lat * 1000) / 1000.0); add(Math.round(t.lon * 1000) / 1000.0)
                add(t.count ?: 1); add(t.confidence().name); add(t.heading?.let { Math.round(it).toInt() } ?: -1); add(t.place)
                // Legacy clients read indices 0..6. Do not lose the reason a record cannot have a pin.
                add(when { t.approaching -> "toward"; t.region -> "region"; else -> "place" })
                add(t.typeGuessed)
            })
        })
        while (frames.isNotEmpty() && now.toEpochMilli() - frames.first().first > 86_400_000L) frames.removeFirst()
        val root = JsonObject()
        root.addProperty("version", 1)
        root.add("frames", JsonArray().apply { for ((at, targets) in frames) add(JsonArray().apply { add(at); add(targets) }) })
        val temp = File(file.parentFile, "." + file.name + ".tmp")
        GZIPOutputStream(temp.outputStream()).use { it.write(root.toString().toByteArray()) }
        temp.setReadable(true, false)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

private fun answering(states: List<ChannelState>, now: Instant) = states.count { it.answered?.let { a -> Duration.between(a, now) <= Duration.ofMinutes(3) } == true }

private fun writeIfDue(output: File, tracker: Tracker, states: List<ChannelState>, written: Instant): Instant {
    val now = Instant.now()
    if (Duration.between(written, now) < Duration.ofSeconds(5)) return written
    val text = json(tracker.snapshot(now), states.size, answering(states, now), now)
    val temp = File(output.parentFile, "." + output.name + ".tmp")
    temp.writeText(text)
    temp.setReadable(true, false)
    Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    return now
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
