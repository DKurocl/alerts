package ua.olex.alerts.relay

import ua.olex.alerts.model.AlertKind
import ua.olex.alerts.model.AlertLocations
import ua.olex.alerts.model.CivilAlert
import ua.olex.alerts.model.LocationKind
import ua.olex.alerts.sources.AirFeed
import ua.olex.alerts.sources.AlertsInUaSource
import ua.olex.alerts.sources.KlymenkoSource
import ua.olex.alerts.sources.SourceHttpException
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

private const val HOME_OBLAST = "3"
private const val HOME_RAION = "$HOME_OBLAST/Хмельницький район"
// Stable local bits for the three raions. A changed set matters even if the oblast stays partial.
private val raions = listOf(HOME_RAION, "3/Кам'янець-Подільський район", "3/Шепетівський район")
private const val ALL = 7
private const val COMMUNITY_ONLY = 8
private fun coverage(active: (String) -> Boolean): Int =
    raions.foldIndexed(0) { index, mask, key -> if (active(key)) mask or (1 shl index) else mask }

private const val PUBLIC = "public"
private const val API = "alerts.in.ua"
private const val COMBINED = "combined"
/** A source that has not answered for this long is left out of the combined state: its last word may no longer be true. */
private val FRESH: Duration = Duration.ofSeconds(90)

/** What one source says about the home raion: "CLEAR", or the alert's level ("RED", "YELLOW") or "ACTIVE" when it gives none. */
internal data class Home(val district: String, val province: String, val onset: Instant?, val mask: Int)

internal fun home(feed: AirFeed): Home {
    val local = feed.raions.getValue(HOME_RAION)
    val province = feed.oblasts.getValue(HOME_OBLAST).state.name
    val mask = if (province == "ACTIVE") ALL else coverage { feed.raions.getValue(it).active }
    return Home(if (local.active) local.level?.name ?: "ACTIVE" else "CLEAR", province, local.since, mask)
}

/**
 * Watches the home oblast's raions in two independent sources and writes every change to SQLite, where civil_push.py sends it to the phone.
 *
 * - The public regional feed, every 10 seconds, no key.
 * - alerts.in.ua's list of active alerts, every 10 seconds halfway between, with the owner's token (the file in ALERTS_IN_UA_TOKEN_FILE,
 *   by default /etc/alerts-relay/alerts-in-ua.token, read at each request so it can be added or changed without a restart). Their limit
 *   is 8 to 10 requests a minute per IP: this is 6, each conditional (If-Modified-Since), and it backs off on HTTP 429 as they ask.
 *
 * Each source's changes are rows of their own. A "combined" row is written when the state the two give together changes: an alert as soon
 * as either reports one, the all-clear only when every source that answered in the last 90 seconds says so. So the faster source decides
 * when an alert starts, neither ends one early, and an outage of one source never holds back the other's news.
 */
fun main(args: Array<String>) {
    if (args.size == 3 && args[0] == "measure-targets") return measureTargets(File(args[1]), args[2].toLong())
    if (args.size == 3 && args[0] == "history-targets") return historyTargets(File(args[1]), args[2].toLong())
    if (args.size == 3 && args[0] == "replay-targets") return replayTargets(File(args[1]), File(args[2]))
    if (args.size == 2 && args[0] in setOf("targets", "probe-targets")) return collectTargets(File(args[1]), args[0] == "probe-targets")
    require(args.size == 2 && args[0] in setOf("collect", "probe")) { "Usage: relay collect|probe DATABASE, or relay targets|probe-targets OUTPUT" }
    val probe = args[0] == "probe"
    val publicFeed = KlymenkoSource()
    val api = AlertsInUaSource()
    val locations = AlertLocations.parse(checkNotNull(Home::class.java.getResource("/regions.txt")) { "Missing regions.txt" }.readText())
    val tokenFile = File(System.getenv("ALERTS_IN_UA_TOKEN_FILE") ?: "/etc/alerts-relay/alerts-in-ua.token")
    DriverManager.getConnection("jdbc:sqlite:" + args[1]).use { db ->
        prepare(db)
        db.autoCommit = false
        // The public feed's observation intervals for the map replay; until it holds a baseline the feed is read in full.
        val history = PublicMapHistory(db)
        val next = mutableMapOf(PUBLIC to Instant.now(), API to Instant.now().plusSeconds(5))
        val retry = mutableMapOf(PUBLIC to 10L, API to 10L)
        var rounds = 0
        do {
            val source = next.minBy { it.value }.key
            val wait = Duration.between(Instant.now(), next.getValue(source)).toMillis()
            if (!probe && wait > 0) Thread.sleep(wait + Random.nextLong(300))
            var delay = 10L
            var quiet = false
            try {
                // Old rows have no coverage. Obtain a full reading on the next scheduled request, including after migration.
                val validator = validator(db, source)?.takeIf { (latest(db, source)?.mask ?: -1) >= 0 }
                val detected = Instant.now()
                val home: Home? = when (source) {
                    PUBLIC -> publicFeed.current(validator?.first.takeIf { history.hasBaseline() }).also { history.record(it, detected) }?.let { feed ->
                        home(feed)
                            .also { confirm(db, source, feed.lastModified, detected) }
                    } ?: run { check(validator != null) { "Missing conditional baseline" }; confirm(db, source, validator.first, detected); null }
                    else -> {
                        val token = tokenFile.takeIf { it.canRead() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
                        if (token == null) { delay = 60; quiet = true; null }
                        else api.activeDetail(token, validator?.first).let { fetch ->
                            confirm(db, source, fetch.lastModified ?: validator?.first, detected)
                            fetch.alerts?.let { home(it, locations) }
                        }
                    }
                }
                if (home != null) observe(db, source, detected, home)
                combine(db, detected)
                db.commit()
                if (probe) println(source + ": " + (if (quiet) "no token" else home?.district ?: "unchanged"))
                retry[source] = 10L
            } catch (e: Exception) {
                db.rollback()
                if (probe && source == PUBLIC) throw e
                val backoff = (retry.getValue(source) * 2).coerceAtMost(600)
                retry[source] = backoff
                val status = (e as? SourceHttpException)?.status
                delay = maxOf(if (status == 401 || status == 403) 600 else backoff, (e as? SourceHttpException)?.retryAfterSeconds ?: 0L)
                System.err.println("$source unavailable: " + e.javaClass.simpleName + (status?.let { " $it" } ?: ""))
            }
            next[source] = Instant.now().plusSeconds(delay.coerceAtMost(86400))
        } while (!probe || ++rounds < 2)
    }
}

/** The home raion in alerts.in.ua's list: under alert when the whole oblast is, the raion is, or a hromada in it is. */
internal fun home(alerts: List<CivilAlert>, locations: AlertLocations): Home {
    val air = alerts.filter { it.kind == AlertKind.AIR }.mapNotNull { a -> locations[a.locationUid]?.let { it to a } }.filter { it.first.oblastUid == HOME_OBLAST }
    val mine = air.filter { (place, _) -> place.kind == LocationKind.OBLAST || place.mapKey == HOME_RAION }
    val whole = air.any { it.first.kind == LocationKind.OBLAST }
    val onset = mine.minOfOrNull { it.second.startedAt }
    val level = when {
        mine.any { it.second.level == ua.olex.alerts.model.AirAlertLevel.RED } -> "RED"
        mine.any { it.second.level == ua.olex.alerts.model.AirAlertLevel.YELLOW } -> "YELLOW"
        mine.isNotEmpty() -> "ACTIVE"
        else -> "CLEAR"
    }
    return Home(
        level,
        if (whole) "ACTIVE" else if (air.isNotEmpty()) "PARTIAL" else "NO_ALERT_REPORTED",
        onset,
        if (whole) ALL else coverage { key -> air.any { (place, _) -> place.mapKey == key } }
            .let { if (it == 0 && air.isNotEmpty()) COMMUNITY_ONLY else it },
    )
}

internal fun prepare(db: Connection) = db.createStatement().use {
    it.execute("CREATE TABLE IF NOT EXISTS observations(id INTEGER PRIMARY KEY, detected TEXT NOT NULL, district TEXT NOT NULL, province TEXT NOT NULL, onset TEXT)")
    it.execute("CREATE TABLE IF NOT EXISTS checkpoint(id INTEGER PRIMARY KEY CHECK(id=1), modified TEXT, confirmed TEXT NOT NULL)")
    it.execute("CREATE TABLE IF NOT EXISTS validators(source TEXT PRIMARY KEY, modified TEXT, confirmed TEXT NOT NULL)")
    val columns = it.executeQuery("PRAGMA table_info(observations)").use { r -> buildSet { while (r.next()) add(r.getString("name")) } }
    // Rows from before the second source are the public feed's.
    if ("source" !in columns) it.execute("ALTER TABLE observations ADD COLUMN source TEXT NOT NULL DEFAULT '$PUBLIC'")
    if ("via" !in columns) it.execute("ALTER TABLE observations ADD COLUMN via TEXT")
    if ("area_mask" !in columns) it.execute("ALTER TABLE observations ADD COLUMN area_mask INTEGER")
    it.execute("CREATE INDEX IF NOT EXISTS observations_source_id ON observations(source,id)")
}

/** The source's Last-Modified and when it last answered. The public feed's also lives in checkpoint, as before. */
private fun validator(db: Connection, source: String): Pair<String?, Instant>? =
    db.prepareStatement("SELECT modified, confirmed FROM validators WHERE source=?").use { q ->
        q.setString(1, source)
        q.executeQuery().use { if (it.next()) it.getString(1) to Instant.parse(it.getString(2)) else null }
    } ?: if (source == PUBLIC) db.createStatement().use { q ->
        q.executeQuery("SELECT modified, confirmed FROM checkpoint WHERE id=1").use { if (it.next()) it.getString(1) to Instant.parse(it.getString(2)) else null }
    } else null

internal fun confirm(db: Connection, source: String, modified: String?, at: Instant) {
    db.prepareStatement("INSERT OR REPLACE INTO validators VALUES(?,?,?)").use {
        it.setString(1, source); it.setString(2, modified); it.setString(3, at.toString()); it.executeUpdate()
    }
    if (source == PUBLIC) db.prepareStatement("INSERT OR REPLACE INTO checkpoint VALUES(1,?,?)").use {
        it.setString(1, modified); it.setString(2, at.toString()); it.executeUpdate()
    }
}

/** Latest state per provider. Older installations only tracked the home district. */
private fun latest(db: Connection, source: String): Home? =
    db.prepareStatement("SELECT district, province, onset, area_mask FROM observations WHERE source=? ORDER BY id DESC LIMIT 1").use { q ->
        q.setString(1, source)
        q.executeQuery().use { row ->
            if (!row.next()) null else Home(row.getString(1), row.getString(2), row.getString(3)?.let(Instant::parse),
                row.getString(4)?.toInt() ?: -1)
        }
    }

internal fun observe(db: Connection, source: String, at: Instant, home: Home, via: String? = null) {
    if (latest(db, source) == home) return
    db.prepareStatement("INSERT INTO observations(detected,district,province,onset,source,via,area_mask) VALUES(?,?,?,?,?,?,?)").use {
        listOf(at.toString(), home.district, home.province, home.onset?.toString(), source, via)
            .forEachIndexed { i, s -> it.setString(i + 1, s) }
        it.setInt(7, home.mask)
        it.executeUpdate()
    }
}

/** A single refresh for a change anywhere in the oblast. No second refresh on confirmation or a level change. */
internal fun combine(db: Connection, now: Instant) {
    val readings = listOf(PUBLIC, API).mapNotNull { source ->
        val confirmed = validator(db, source)?.second ?: return@mapNotNull null
        if (Duration.between(confirmed, now) > FRESH) return@mapNotNull null
        latest(db, source)?.let { source to it }
    }
    if (readings.isEmpty() || readings.none { it.second.mask >= 0 }) return
    val local = readings.filter { it.second.district != "CLEAR" }
    val last = latest(db, COMBINED)
    val mask = readings.fold(0) { union, (_, state) ->
        // Preserve the legacy home warning until that provider has its first complete reading or expires.
        union or (if (state.mask >= 0) state.mask else if (state.district == "CLEAR") 0 else 1)
    }
    val previous = last?.let { if (it.mask >= 0) it.mask else if (it.district == "CLEAR") 0 else 1 }
    if (previous == mask) return
    val state = Home(
        local.firstOrNull()?.second?.district ?: "CLEAR",
        when {
            mask == 0 -> "NO_ALERT_REPORTED"
            mask and ALL == ALL -> "ACTIVE"
            else -> "PARTIAL"
        },
        local.mapNotNull { it.second.onset }.minOrNull(),
        mask,
    )
    val via = readings.filter { mask == 0 || it.second.mask > 0 }.joinToString(",") { it.first }
    observe(db, COMBINED, now, state, via)
}
