package ua.olex.alerts.relay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Place
import ua.olex.alerts.model.ThreatPoint
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.sources.FusedTarget
import ua.olex.alerts.sources.MonitorChannel
import ua.olex.alerts.sources.MonitorParser
import ua.olex.alerts.sources.Report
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

/** NEPTUN as one source among the channels: its tracks are reports with their own ids, weighed like an intelligence channel. */
internal val NEPTUN_SOURCE = MonitorChannel("NEPTUN", SourceKind.PROVIDER)

/** How often a channel is read: the Air Force and the two intelligence channels most often, the aggregators least. */
private fun intervalOf(kind: SourceKind): Long = when (kind) {
    SourceKind.OFFICIAL, SourceKind.INTEL -> 15
    SourceKind.REGIONAL -> 40
    SourceKind.AGGREGATOR -> 60
    // NEPTUN's terms: REST no more often than every 5 seconds.
    SourceKind.PROVIDER -> 5
}

/** What the relay knows of one channel: its posts of the last hour and a half, the newest post number, when to read it next. */
private class ChannelState(val channel: MonitorChannel) {
    val reader = TelegramChannel(channel.name)
    val posts = LinkedHashMap<String, TgPost>()
    var newest: Long? = null
    var next: Instant = Instant.now().plusMillis(Random.nextLong(intervalOf(channel.kind) * 1000))
    var failures = 0
    var answered: Instant? = null
}

/** NEPTUN's side of the picture: the anchor last fed per track, its region-only rows, when it last answered. */
internal class NeptunState {
    val fed = HashMap<String, Instant>()
    var areas: List<JsonObject> = emptyList()
    var answered: Instant? = null
    var next: Instant = Instant.EPOCH
    var failures = 0

    fun current(now: Instant) = answered?.let { Duration.between(it, now) <= Duration.ofMinutes(2) } == true

    /** Feeds a snapshot to [tracker]: each track's newest confirmed place once, and the end of tracks NEPTUN no longer lists. */
    fun apply(read: Neptun.Read, tracker: Tracker, now: Instant) {
        for (t in read.tracks) {
            if (fed[t.key]?.let { !t.at.isAfter(it) } == true) continue
            fed[t.key] = t.at
            tracker.add(report(t))
        }
        fed.keys.retainAll(read.active)
        tracker.forget("neptun", read.active, now)
        areas = read.areas
        answered = now
    }

    private fun report(t: Neptun.Track): Report {
        val point = ThreatPoint(t.place, t.lon, t.lat, null, false)
        val threat = ua.olex.alerts.model.Threat(t.key + "@" + t.at.toEpochMilli(), t.at, t.type ?: ThreatType.DRONE, listOf(point), "", t.heading)
        return Report(NEPTUN_SOURCE, threat, t.type, t.count, t.key + "@" + t.at.toEpochMilli(), t.key, t.speedKmh)
    }
}

/**
 * relay targets OUTPUT: reads the monitoring channels of monitor-channels.txt in turn (only the posts after the last one seen) and NEPTUN's
 * public snapshot every 5 seconds, folds every line that places a target and every NEPTUN track into [Tracker], and every five seconds
 * writes what it holds to OUTPUT, a small JSON file nginx serves to the phone. The texts of the posts never leave the relay: only kinds,
 * places, counts, routes and the names of the sources that reported each target.
 */
internal fun collectTargets(output: File, probe: Boolean) {
    val gazetteer = places("places.txt")
    val villages = places("villages.txt")
    val states = monitorChannels().map(::ChannelState)
    val tracker = Tracker(gazetteer)
    val neptun = NeptunState()
    val fed = HashSet<String>()
    var written = Instant.EPOCH
    var logged = Instant.now()
    val day = ReplayRecord(File(output.parentFile, "targets-day.json.gz"))
    if (!probe) OutageWatch(File(output.parentFile, "outages.json")).start()
    var pauseUntil = Instant.EPOCH
    var rounds = 0
    while (true) {
        if (Instant.now() >= neptun.next) {
            try {
                val now = Instant.now()
                neptun.apply(Neptun.read(Neptun.fetchBody(), now), tracker, now)
                neptun.failures = 0
                if (probe) println("NEPTUN: " + neptun.fed.size + " tracks with a point, " + neptun.areas.size + " region-only")
            } catch (e: Exception) {
                neptun.failures++
                System.err.println("NEPTUN unavailable: " + e.javaClass.simpleName)
            }
            val backoff = if (neptun.failures == 0) 0L else minOf(60L, 5L * (1L shl minOf(neptun.failures, 4)))
            neptun.next = Instant.now().plusSeconds(intervalOf(SourceKind.PROVIDER) + backoff)
        }
        val state = states.minBy { it.next }
        val due = minOf(state.next, neptun.next)
        val wait = maxOf(Duration.between(Instant.now(), due).toMillis(), Duration.between(Instant.now(), pauseUntil).toMillis())
        if (!probe && wait > 0) Thread.sleep(minOf(wait, 5000))
        if (!probe && Instant.now() < state.next) { written = writeIfDue(output, tracker, states, neptun, written); continue }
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
        written = writeIfDue(output, tracker, states, neptun, written)
        if (!probe) day.recordIfDue(tracker, Instant.now())
        // Every ten minutes the journal says how the tracker decided: how many targets it began, how many reports moved one, how many
        // only confirmed a place it had passed (late channels), how many groups it joined.
        if (!probe && Duration.between(logged, Instant.now()) >= Duration.ofMinutes(10)) {
            logged = Instant.now()
            println("tracker " + tracker.stats + " shown " + tracker.snapshot(logged).size + " neptun " + (if (neptun.current(logged)) "answering" else "silent"))
        }
        if (probe && ++rounds >= states.size) {
            val now = Instant.now()
            println(json(tracker.snapshot(now), states.size + 1, answering(states, neptun, now), now, neptun.areas, neptun.current(now)))
            return
        }
    }
}

/**
 * relay measure-targets DIR MINUTES: the same reading as [collectTargets] for MINUTES, with two trackers side by side: one fed by the
 * channels alone (to compare independently with NEPTUN) and one fed by the channels and NEPTUN (what the phone gets). Every minute it
 * writes DIR/snap-EPOCH.json with both pictures and NEPTUN's raw snapshot; DIR/delays.txt has, for every report read after a channel's
 * first page, the channel, its kind, the seconds from the post to the relay reading it and the seconds to the next picture.
 * Nothing is written for the phone and nothing is pushed. scripts/measure_targets.py reads the result.
 */
internal fun measureTargets(dir: File, minutes: Long) {
    dir.mkdirs()
    val gazetteer = places("places.txt")
    val villages = places("villages.txt")
    val states = monitorChannels().map(::ChannelState)
    val channelsOnly = Tracker(gazetteer)
    val fused = Tracker(gazetteer)
    val neptun = NeptunState()
    val fed = HashSet<String>()
    val delays = File(dir, "delays.txt").bufferedWriter()
    var lastBody: String? = null
    var snapped = Instant.EPOCH
    var pauseUntil = Instant.EPOCH
    val end = Instant.now().plusSeconds(minutes * 60)
    while (Instant.now() < end) {
        if (Instant.now() >= neptun.next) {
            try {
                val now = Instant.now()
                val body = Neptun.fetchBody()
                neptun.apply(Neptun.read(body, now), fused, now)
                lastBody = body
                neptun.failures = 0
            } catch (e: Exception) {
                neptun.failures++
                System.err.println("NEPTUN unavailable: " + e.javaClass.simpleName)
            }
            neptun.next = Instant.now().plusSeconds(5L + if (neptun.failures == 0) 0L else minOf(60L, 5L shl minOf(neptun.failures, 4)))
        }
        val now0 = Instant.now()
        if (Duration.between(snapped, now0) >= Duration.ofSeconds(60)) {
            snapped = now0
            val snap = JsonObject()
            snap.addProperty("t", now0.toEpochMilli())
            snap.add("fused", com.google.gson.JsonParser.parseString(json(fused.snapshot(now0), states.size + 1, answering(states, neptun, now0), now0,
                if (neptun.current(now0)) neptun.areas else emptyList(), neptun.current(now0))))
            snap.add("channels", com.google.gson.JsonParser.parseString(json(channelsOnly.snapshot(now0), states.size, answering(states, NeptunState(), now0), now0)))
            lastBody?.let { snap.add("neptun", com.google.gson.JsonParser.parseString(it)) }
            File(dir, "snap-" + now0.toEpochMilli() + ".json").writeText(snap.toString())
            delays.flush()
            println("snapshot " + now0 + ": fused " + fused.snapshot(now0).size + ", channels " + channelsOnly.snapshot(now0).size +
                ", answering " + answering(states, neptun, now0) + " of " + (states.size + 1))
        }
        val state = states.minBy { it.next }
        val due = minOf(state.next, neptun.next)
        val wait = maxOf(Duration.between(Instant.now(), due).toMillis(), Duration.between(Instant.now(), pauseUntil).toMillis())
        if (wait > 0) Thread.sleep(minOf(wait, 2000))
        if (Instant.now() < state.next || Instant.now() < pauseUntil) continue
        val first = state.newest == null
        try {
            val fresh = state.reader.since(state.newest)
            val now = Instant.now()
            for (post in fresh) state.posts[post.id] = post
            fresh.mapNotNull { it.id.substringAfterLast('/').toLongOrNull() }.maxOrNull()?.let { state.newest = maxOf(state.newest ?: 0, it) }
            state.posts.values.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(90) }
            if (state.channel.kind == SourceKind.OFFICIAL) ua.olex.alerts.sources.ThreatParser.standDowns(fresh).forEach {
                channelsOnly.standDown(it); fused.standDown(it)
            }
            if (fresh.isNotEmpty()) {
                MonitorParser.readAll(state.posts.values.toList(), state.channel, gazetteer, villages)
                    .filter { Duration.between(it.at, now) <= Duration.ofMinutes(40) && fed.add(state.channel.name + "/" + it.threat.id) }
                    .forEach { r ->
                        channelsOnly.add(r); fused.add(r)
                        if (!first) delays.write(state.channel.name + " " + state.channel.kind + " " + Duration.between(r.at, now).seconds + "\n")
                    }
            }
            state.failures = 0
            state.answered = now
        } catch (e: Exception) {
            state.failures++
            val status = (e as? SourceHttpException)?.status
            if (status == 429) pauseUntil = Instant.now().plusSeconds((e as SourceHttpException).retryAfterSeconds ?: 60)
            System.err.println(state.channel.name + " unavailable: " + e.javaClass.simpleName + (status?.let { " $it" } ?: ""))
        }
        val backoff = if (state.failures == 0) 0L else minOf(600L, intervalOf(state.channel.kind) * (1L shl minOf(state.failures, 4)))
        state.next = Instant.now().plusSeconds(intervalOf(state.channel.kind) + backoff).plusMillis(Random.nextLong(2000))
    }
    delays.close()
    println("tracker channels-only " + channelsOnly.stats + ", fused " + fused.stats)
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
                // Frames of the NEPTUN-only relay (version 2) share the layout and carry NEPTUN at index 9, so the day goes on.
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

    fun recordIfDue(tracker: Tracker, now: Instant) {
        if (Duration.between(last, now) < Duration.ofSeconds(60)) return
        last = now
        record(now, tracker.snapshot(now))
    }

    /** NEPTUN's own snapshot in the version 2 layout, kept for the NEPTUN-only feed and its tests. */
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
                // The map credits NEPTUN wherever a target it reported is shown.
                add(if (NEPTUN_SOURCE.name in t.sources) "NEPTUN" else "")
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

private fun answering(states: List<ChannelState>, neptun: NeptunState, now: Instant) =
    states.count { it.answered?.let { a -> Duration.between(a, now) <= Duration.ofMinutes(3) } == true } + (if (neptun.current(now)) 1 else 0)

private fun writeIfDue(output: File, tracker: Tracker, states: List<ChannelState>, neptun: NeptunState, written: Instant): Instant {
    val now = Instant.now()
    if (Duration.between(written, now) < Duration.ofSeconds(5)) return written
    val live = neptun.current(now)
    val text = json(tracker.snapshot(now), states.size + 1, answering(states, neptun, now), now, if (live) neptun.areas else emptyList(), live)
    val temp = File(output.parentFile, "." + output.name + ".tmp")
    temp.writeText(text)
    temp.setReadable(true, false)
    Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    return now
}

/**
 * targets.json, version 3: the fused targets with their routes and, when their way is known, where they can be by now ("est"), plus
 * NEPTUN's region-only rows. "provider" is NEPTUN while NEPTUN data is in the file, so the phone shows the link its terms ask for.
 * Version 3 is new so that a phone without that link rejects the file instead of showing NEPTUN's data without it.
 */
internal fun json(
    targets: List<FusedTarget>, channels: Int, answering: Int, now: Instant,
    areas: List<JsonObject> = emptyList(), neptun: Boolean = false,
): String {
    val root = JsonObject()
    root.addProperty("version", 3)
    if (neptun || areas.isNotEmpty() || targets.any { NEPTUN_SOURCE.name in it.sources }) root.addProperty("provider", "NEPTUN")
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
        t.estimate?.let { (lat, lon) -> add("est", JsonArray().apply { add(Math.round(lat * 10_000) / 10_000.0); add(Math.round(lon * 10_000) / 10_000.0) }) }
        t.speedKmh?.let { addProperty("speed", Math.round(it).toInt()) }
        addProperty("first", t.firstSeen.toEpochMilli())
        addProperty("updated", t.updated.toEpochMilli())
        addProperty("confidence", t.confidence().name)
        addProperty("official", t.official)
        add("sources", JsonArray().apply { t.sources.forEach { add(it) } })
        add("trail", JsonArray().apply { t.trail.forEach { (lat, lon, at) -> add(JsonArray().apply { add(lat); add(lon); add(at.toEpochMilli()) }) } })
    })
    areas.forEach(list::add)
    root.add("targets", list)
    return root.toString()
}
