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

/**
 * How soon a regional channel or an aggregator is read again: every 30 s while it posted in the last 15 minutes, every 40 s while all
 * channels together posted 30 times or more in the last 10 minutes, every 3 minutes otherwise. The Air Force and the intelligence channels
 * stay at 15 s. Simulated on the 60 recorded hours (2026-12-19 to 22, 26 489 posts) against fixed reads (40 s regional, 60 s aggregator):
 * half of all posts were read within 15 s instead of 21, nine in ten within 29 s instead of 39, the first post of a channel after 15 quiet
 * minutes as fast as before (21 s, 40 s), for 12% more reads.
 */
internal class ReadPace {
    private val recent = ArrayDeque<Instant>()

    fun saw(posts: List<Instant>, now: Instant) {
        recent.addAll(posts)
        while (recent.isNotEmpty() && Duration.between(recent.first(), now) > BUSY_WINDOW) recent.removeFirst()
        if (recent.size > 5000) repeat(recent.size - 5000) { recent.removeFirst() }
    }

    fun seconds(kind: SourceKind, lastPost: Instant?, now: Instant): Long {
        if (kind != SourceKind.REGIONAL && kind != SourceKind.AGGREGATOR) return intervalOf(kind)
        if (lastPost != null && Duration.between(lastPost, now) <= HOT_WINDOW) return 30
        val busy = recent.count { Duration.between(it, now) <= BUSY_WINDOW } >= 30
        return if (busy) 40 else 180
    }

    private companion object {
        val HOT_WINDOW: Duration = Duration.ofMinutes(15)
        val BUSY_WINDOW: Duration = Duration.ofMinutes(10)
    }
}

/**
 * Whether a channel read may go out now: its turn has come and Telegram's 429 pause is over. A 429 holds every channel, so a read during
 * the pause would only earn a longer one. NEPTUN is another host and keeps its own schedule.
 */
internal fun channelDue(now: Instant, next: Instant, pauseUntil: Instant): Boolean = now >= next && now >= pauseUntil

/** What the relay knows of one channel: its posts of the last hour and a half, the newest post number, when to read it next. */
private class ChannelState(val channel: MonitorChannel) {
    var lastPost: Instant? = null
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
/** Drones the map draws: of a moving drone kind, placed at a town, not weakly reported. */
internal fun busyDrones(targets: List<FusedTarget>): Int = targets.count {
    it.type in setOf(ThreatType.DRONE, ThreatType.JET_DRONE) && !it.region && it.confidence() != ua.olex.alerts.sources.FusedConfidence.LOW
}

internal fun collectTargets(output: File, probe: Boolean) {
    val gazetteer = places("places.txt")
    val villages = places("villages.txt")
    val states = monitorChannels().map(::ChannelState)
    val tracker = Tracker(gazetteer)
    val neptun = NeptunState()
    val sky = HomeSky()
    val fed = HashSet<String>()
    var written = Instant.EPOCH
    var logged = Instant.now()
    val day = ReplayRecord(File(output.parentFile, "targets-day.json.gz"))
    if (!probe) OutageWatch(File(output.parentFile, "outages.json")).start()
    // Busy nights are recorded for an offline replay, outside the served folder (ALERTS_RECORDINGS, else ~/alerts-recordings).
    val busy = if (probe) null else BusyRecorder(File(System.getenv("ALERTS_RECORDINGS") ?: (System.getProperty("user.home") + "/alerts-recordings")))
    var counted = Instant.EPOCH
    var pauseUntil = Instant.EPOCH
    var rounds = 0
    val pace = ReadPace()
    while (true) {
        if (Instant.now() >= neptun.next) {
            try {
                val now = Instant.now()
                val body = Neptun.fetchBody()
                neptun.apply(Neptun.read(body, now), tracker, now)
                busy?.neptun(body, now)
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
        if (!probe && !channelDue(Instant.now(), state.next, pauseUntil)) { written = writeIfDue(output, tracker, states, neptun, sky, written); continue }
        try {
            val fresh = state.reader.since(state.newest)
            val now = Instant.now()
            for (post in fresh) state.posts[post.id] = post
            fresh.mapNotNull { it.id.substringAfterLast('/').toLongOrNull() }.maxOrNull()?.let { state.newest = maxOf(state.newest ?: 0, it) }
            state.posts.values.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(90) }
            fresh.maxOfOrNull { it.at }?.let { at -> state.lastPost = maxOf(state.lastPost ?: at, at) }
            pace.saw(fresh.map { it.at }, now)
            sky.posts(state.channel, fresh)
            busy?.channel(state.channel.name, fresh, now)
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
        state.next = Instant.now().plusSeconds(pace.seconds(state.channel.kind, state.lastPost, Instant.now()) + backoff).plusMillis(Random.nextLong(2000))
        if (fed.size > 50_000) fed.clear()
        written = writeIfDue(output, tracker, states, neptun, sky, written)
        if (!probe) day.recordIfDue(tracker, Instant.now())
        if (busy != null && Duration.between(counted, Instant.now()) >= Duration.ofSeconds(60)) {
            counted = Instant.now()
            busy.update(busyDrones(tracker.snapshot(counted)), counted)
        }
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
 * The relay's two pictures for measurements: one tracker fed by the channels alone (to compare independently with NEPTUN) and one fed by
 * the channels and NEPTUN (what the phone gets). Live reads ([measureTargets]) and a recorded corpus ([replayTargets]) feed it the same
 * way, so a change to the tracker can be checked on recorded nights in seconds.
 */
internal class Picture(private val gazetteer: Gazetteer, private val villages: Gazetteer, val channels: List<MonitorChannel>) {
    val channelsOnly = Tracker(gazetteer)
    val fused = Tracker(gazetteer)
    val neptun = NeptunState()
    val sky = HomeSky()
    private val fed = HashSet<String>()
    private val posts = HashMap<String, LinkedHashMap<String, TgPost>>()
    private val answered = HashMap<String, Instant>()
    var lastBody: String? = null

    /** A channel's new posts read at [now]: returns the reports that went to the trackers. */
    fun channel(channel: MonitorChannel, fresh: List<TgPost>, now: Instant): List<Report> {
        val held = posts.getOrPut(channel.name) { LinkedHashMap() }
        for (post in fresh) held[post.id] = post
        held.values.removeAll { Duration.between(it.at, now) > Duration.ofMinutes(90) }
        answered[channel.name] = now
        sky.posts(channel, fresh)
        if (channel.kind == SourceKind.OFFICIAL) ua.olex.alerts.sources.ThreatParser.standDowns(fresh).forEach { channelsOnly.standDown(it); fused.standDown(it) }
        if (fresh.isEmpty()) return emptyList()
        val reports = MonitorParser.readAll(held.values.toList(), channel, gazetteer, villages)
            .filter { Duration.between(it.at, now) <= Duration.ofMinutes(40) && fed.add(channel.name + "/" + it.threat.id) }
        reports.forEach { channelsOnly.add(it); fused.add(it) }
        return reports
    }

    fun neptun(body: String, now: Instant) {
        neptun.apply(Neptun.read(body, now), fused, now)
        lastBody = body
    }

    private fun answering(now: Instant) = answered.values.count { Duration.between(it, now) <= Duration.ofMinutes(3) }

    fun snap(now: Instant): JsonObject = JsonObject().apply {
        val live = neptun.current(now)
        addProperty("t", now.toEpochMilli())
        val targets = fused.snapshot(now)
        add("fused", com.google.gson.JsonParser.parseString(json(targets, channels.size + 1, answering(now) + (if (live) 1 else 0), now,
            if (live) neptun.areas else emptyList(), live, sky.state(now, targets))))
        add("channels", com.google.gson.JsonParser.parseString(json(channelsOnly.snapshot(now), channels.size, answering(now), now)))
        lastBody?.let { add("neptun", com.google.gson.JsonParser.parseString(it)) }
    }
}

/**
 * relay measure-targets DIR MINUTES: the same reading as [collectTargets] for MINUTES into a [Picture]. Every minute it writes
 * DIR/snap-EPOCH.json with both pictures and NEPTUN's raw snapshot; DIR/delays.txt has, for every report read after a channel's first
 * page, the channel, its kind and the seconds from the post to the relay reading it; DIR/corpus.jsonl records every read (channel posts
 * and NEPTUN bodies with the time they were read) for [replayTargets]. Nothing is written for the phone and nothing is pushed.
 * scripts/measure_targets.py reads the result.
 */
internal fun measureTargets(dir: File, minutes: Long) {
    dir.mkdirs()
    val gazetteer = places("places.txt")
    val villages = places("villages.txt")
    val states = monitorChannels().map(::ChannelState)
    val picture = Picture(gazetteer, villages, states.map { it.channel })
    val neptun = picture.neptun
    val delays = File(dir, "delays.txt").bufferedWriter()
    val corpus = File(dir, "corpus.jsonl").bufferedWriter()
    var snapped = Instant.EPOCH
    var pauseUntil = Instant.EPOCH
    val end = Instant.now().plusSeconds(minutes * 60)
    val pace = ReadPace()
    while (Instant.now() < end) {
        if (Instant.now() >= neptun.next) {
            try {
                val now = Instant.now()
                val body = Neptun.fetchBody()
                picture.neptun(body, now)
                corpus.write(JsonObject().apply { addProperty("t", now.toEpochMilli()); addProperty("n", body) }.toString() + "\n")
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
            File(dir, "snap-" + now0.toEpochMilli() + ".json").writeText(picture.snap(now0).toString())
            delays.flush(); corpus.flush()
            println("snapshot " + now0 + ": fused " + picture.fused.snapshot(now0).size + ", channels " + picture.channelsOnly.snapshot(now0).size)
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
            fresh.mapNotNull { it.id.substringAfterLast('/').toLongOrNull() }.maxOrNull()?.let { state.newest = maxOf(state.newest ?: 0, it) }
            fresh.maxOfOrNull { it.at }?.let { at -> state.lastPost = maxOf(state.lastPost ?: at, at) }
            pace.saw(fresh.map { it.at }, now)
            corpus.write(JsonObject().apply {
                addProperty("t", now.toEpochMilli()); addProperty("c", state.channel.name)
                add("p", JsonArray().apply { fresh.forEach { p -> add(JsonArray().apply { add(p.id); add(p.at.toEpochMilli()); add(p.text) }) } })
            }.toString() + "\n")
            for (r in picture.channel(state.channel, fresh, now)) {
                if (!first) delays.write(state.channel.name + " " + state.channel.kind + " " + Duration.between(r.at, now).seconds + "\n")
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
        state.next = Instant.now().plusSeconds(pace.seconds(state.channel.kind, state.lastPost, Instant.now()) + backoff).plusMillis(Random.nextLong(2000))
    }
    delays.close(); corpus.close()
    println("tracker channels-only " + picture.channelsOnly.stats + ", fused " + picture.fused.stats)
}

/**
 * relay replay-targets CORPUS DIR: feeds a corpus.jsonl that [measureTargets] recorded into a fresh [Picture] in the order it was read,
 * on the recorded clock, and writes the same minute snapshots to DIR. A night of reading replays in seconds.
 */
internal fun replayTargets(corpus: File, dir: File) {
    dir.mkdirs()
    val picture = Picture(places("places.txt"), places("villages.txt"), monitorChannels())
    val byName = picture.channels.associateBy { it.name }
    // MUTE=a,b replays without those channels, to weigh what each one adds.
    val muted = System.getenv("MUTE")?.split(',')?.toSet().orEmpty()
    if (System.getenv("TRACE") != null) File(dir, "trace.txt").printWriter().let { out -> picture.fused.trace = { out.println(it); out.flush() } }
    var snapped: Instant? = null
    corpus.useLines { lines ->
        for (line in lines) {
            if (line.isBlank()) continue
            val o = com.google.gson.JsonParser.parseString(line).asJsonObject
            val now = Instant.ofEpochMilli(o.get("t").asLong)
            if (snapped == null) snapped = now
            while (Duration.between(snapped, now) >= Duration.ofSeconds(60)) {
                snapped = snapped!!.plusSeconds(60)
                File(dir, "snap-" + snapped!!.toEpochMilli() + ".json").writeText(picture.snap(snapped!!).toString())
            }
            o.get("n")?.let { runCatching { picture.neptun(it.asString, now) } }
            val channel = o.get("c")?.asString?.takeIf { it !in muted }?.let(byName::get) ?: continue
            val posts = o.getAsJsonArray("p").map { p -> p.asJsonArray.let { TgPost(it[0].asString, Instant.ofEpochMilli(it[1].asLong), it[2].asString) } }
            picture.channel(channel, posts, now)
        }
    }
    println("replayed: channels-only " + picture.channelsOnly.stats + ", fused " + picture.fused.stats)
}

/**
 * relay history-targets DIR HOURS: the last HOURS of every monitoring channel, read backwards page by page from its public preview,
 * as DIR/corpus.jsonl for [replayTargets]: each post is read 45 seconds after it was posted (the median delay measured live, 2026-12-22),
 * one post a read. NEPTUN keeps no history, so the corpus has channels only. DIR/hours.txt counts the posts of each hour.
 * Reads at most one page every half second and waits as long as a 429 asks.
 */
internal fun historyTargets(dir: File, hours: Long) {
    dir.mkdirs()
    val since = Instant.now().minus(Duration.ofHours(hours))
    val frames = ArrayList<Triple<Long, String, TgPost>>()
    for (channel in monitorChannels()) {
        val reader = TelegramChannel(channel.name)
        var page = runCatching { reader.latest() }.getOrElse { System.err.println(channel.name + " unavailable: " + it.javaClass.simpleName); emptyList() }
        var pages = 0
        while (page.isNotEmpty() && pages < 400) {
            page.filter { it.at >= since }.forEach { frames += Triple(it.at.plusSeconds(45).toEpochMilli(), channel.name, it) }
            val oldest = page.minOf { it.at }
            val first = page.mapNotNull { it.id.substringAfterLast('/').toLongOrNull() }.minOrNull() ?: break
            if (oldest < since) break
            page = emptyList()
            for (attempt in 1..5) {
                Thread.sleep(500)
                try { page = reader.before(first); pages++; break } catch (e: SourceHttpException) {
                    if (e.status != 429) { System.err.println(channel.name + " stopped: HTTP " + e.status); break }
                    Thread.sleep(1000L * (e.retryAfterSeconds ?: 30))
                } catch (e: Exception) { System.err.println(channel.name + " stopped: " + e.javaClass.simpleName); break }
            }
        }
        println(channel.name + ": " + frames.count { it.second == channel.name } + " posts in " + (pages + 1) + " pages")
    }
    frames.sortBy { it.first }
    File(dir, "corpus.jsonl").bufferedWriter().use { out ->
        for ((t, name, post) in frames) out.write(JsonObject().apply {
            addProperty("t", t); addProperty("c", name)
            add("p", JsonArray().apply { add(JsonArray().apply { add(post.id); add(post.at.toEpochMilli()); add(post.text) }) })
        }.toString() + "\n")
    }
    File(dir, "hours.txt").writeText(frames.groupingBy { Instant.ofEpochMilli(it.first).toString().take(13) }.eachCount().toSortedMap()
        .entries.joinToString("\n") { it.key + " " + it.value } + "\n")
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

private fun writeIfDue(output: File, tracker: Tracker, states: List<ChannelState>, neptun: NeptunState, sky: HomeSky, written: Instant): Instant {
    val now = Instant.now()
    if (Duration.between(written, now) < Duration.ofSeconds(5)) return written
    val live = neptun.current(now)
    val targets = tracker.snapshot(now)
    val text = json(targets, states.size + 1, answering(states, neptun, now), now, if (live) neptun.areas else emptyList(), live, sky.state(now, targets))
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
    /** Since when a home channel says no targets remain near home, and which channel ([HomeSky]). */
    sky: Triple<Instant, HomeSky.Level, String>? = null,
): String {
    val root = JsonObject()
    root.addProperty("version", 3)
    sky?.let { (at, level, source) ->
        root.add("sky", JsonObject().apply { addProperty("since", at.toEpochMilli()); addProperty("level", level.name); addProperty("source", source) })
    }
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
