package ua.olex.alerts.data

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ua.olex.alerts.model.AirAlertLevel
import ua.olex.alerts.model.AirAlertPeriod
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduleDay
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.sources.AlertsInUaSource
import ua.olex.alerts.sources.HoeOutageSource
import ua.olex.alerts.sources.SourceHttpException
import ua.olex.alerts.sources.GridParser
import ua.olex.alerts.sources.KlymenkoSource
import ua.olex.alerts.sources.TelegramChannel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import ua.olex.alerts.model.mergeOutages
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

enum class CivilProvider { PUBLIC, ALERTS_IN_UA, BOTH }

data class QueueSchedule(
    val date: LocalDate,
    val queue: QueueId,
    val intervals: List<OutageInterval>,
    val fetchedAt: Instant,
    val manual: Boolean,
    val revision: ScheduleRevision? = null,
)

/** Last different publication this phone saw. A null before means first seen here. */
data class ScheduleRevision(val at: Instant, val before: List<OutageInterval>?)

/**
 * One reading of the alert map. [activeRaions] holds the raions under alert with their start where the feed gives it; null when this
 * reading had no raion detail (the fallback source), which is different from an empty map: every raion is calm.
 */
data class AirSnapshot(
    val states: Map<String, AirAlertState>, val checkedAt: Instant, val activeRaions: Map<String, Instant?>? = null,
    /** The level of each alert, keyed like [states] (an oblast uid) or like [activeRaions] (a raion); absent when the feed gives none. */
    val levels: Map<String, ua.olex.alerts.model.AirAlertLevel> = emptyMap(),
    /** Older cache entries predate attribution. */
    val provider: CivilProvider? = null,
) {
    /** Whether the raion "<oblast uid>/<name>" is under alert; null when this reading cannot say. */
    fun raionActive(key: String): Boolean? = activeRaions?.let { key in it }

    /** The level of the alert on an oblast or raion key, falling back from a raion to its whole oblast. */
    fun levelOf(key: String): ua.olex.alerts.model.AirAlertLevel? = levels[key] ?: levels[key.substringBefore('/')]

    /**
     * The screen's clock ticks once a minute, so a reading taken since the last tick is a little "in the future": that is fresh, not stale.
     * Saver and Push read every 15 minutes (Push also when a push asks), so their readings stay fresh for 20; with Live's four, the tile,
     * the widget and the class reminder called Push mode's reading unknown most of the time, during an alert too.
     */
    fun isFresh(now: Instant, mode: PollMode): Boolean =
        Duration.between(checkedAt, now) in Duration.ofMinutes(-2)..(if (mode == PollMode.SAVER || mode == PollMode.PUSH) Duration.ofMinutes(20) else Duration.ofMinutes(4))
}

data class AlertHistory(val periods: List<AirAlertPeriod>, val fetchedAt: Instant)

enum class SourceStatus { NO_TOKEN, CHECKING, AVAILABLE, UNAVAILABLE, UNAUTHORIZED, RATE_LIMITED }

class AlertsRepository private constructor(private val context: Context) {
    private val dao = Room.databaseBuilder(context, AlertsDatabase::class.java, "alerts.db").build().alerts()
    val preferences = AlertPreferences(context)
    private val outages = HoeOutageSource()
    private val air = AlertsInUaSource()
    private val feed = KlymenkoSource()
    private val scheduleLock = Mutex()
    private val airLock = Mutex()
    val scheduleStatus = MutableStateFlow(SourceStatus.CHECKING)
    val alertStatus = MutableStateFlow(SourceStatus.CHECKING)
    /** When air data last arrived in this process, for the Live mode watchdog. */
    var lastAirSuccess: Instant? = null
        private set
    private var lastAirAttempt: Instant? = null
    private val backoff = CivilBackoff()
    val historyStatus = MutableStateFlow(SourceStatus.CHECKING)

    fun schedules(today: LocalDate): Flow<List<QueueSchedule>> =
        dao.observeSchedule(today.minusDays(1).toString(), today.plusDays(1).toString())
            .combine(dao.observeRevisions().distinctUntilChanged(), ::withRevisions)

    /** Every stored schedule of the last 30 days up to today, for the History page. */
    fun scheduleHistory(today: LocalDate): Flow<List<QueueSchedule>> =
        dao.observeSchedule(today.minusDays(KEEP_DAYS).toString(), today.toString()).map(::selectSchedules)

    suspend fun publishedSchedules(date: LocalDate): List<QueueSchedule> =
        selectSchedules(dao.schedule(date.minusDays(1).toString(), date.toString()).filterNot { it.manual })

    suspend fun scheduleNow(today: LocalDate): List<QueueSchedule> =
        selectSchedules(dao.schedule(today.minusDays(1).toString(), today.plusDays(1).toString()))

    suspend fun saveManual(date: LocalDate, queue: QueueId, intervals: List<OutageInterval>) {
        dao.saveSchedule(listOf(ScheduleRow(date.toString(), queue.toString(), true,
            encodeIntervals(intervals), Instant.now().toEpochMilli())))
    }

    suspend fun clearManual(date: LocalDate, queue: QueueId) = dao.deleteManual(date.toString(), queue.toString())

    suspend fun refreshSchedule(today: LocalDate = LocalDate.now(outageZone)): Boolean = scheduleLock.withLock {
        try {
            android.util.Log.i("AlertsPoll", "schedule request")
            // The relay's reading first: a change of the page's wording then needs only a relay deploy. The page itself when the relay
            // has no fresh readable schedule for today.
            val days = relaySchedule(today) ?: withContext(Dispatchers.IO) { outages.schedule(today) }
            val now = Instant.now().toEpochMilli()
            dao.savePublication(today.toString(), today.plusDays(1).toString(), days.flatMap { day ->
                day.queues.map { (queue, intervals) ->
                    ScheduleRow(day.date.toString(), queue.toString(), false, encodeIntervals(intervals), now)
                }
            })
            days.forEach { day -> day.unreadable.forEach { dao.deletePublished(day.date.toString(), it.toString()) } }
            dao.trimSchedules(today.minusDays(KEEP_DAYS).toString())
            scheduleStatus.value = SourceStatus.AVAILABLE
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            scheduleStatus.value = SourceStatus.UNAVAILABLE
            false
        }
    }

    // Room re-runs every query on AirRow after any write to that table (notes, the battery log, each reading). Dropping an unchanged
    // row before the decode keeps those writes from re-parsing everything the screen shows.
    val currentAir: Flow<AirSnapshot?> = dao.observeAir(CURRENT).distinctUntilChanged().map { it?.toSnapshot() }

    /** Every alerts.in.ua location uid placed on the map (assets/regions.txt), read once. */
    private val locations by lazy {
        ua.olex.alerts.model.AlertLocations.parse(context.assets.open("regions.txt").bufferedReader().use { it.readText() })
    }

    /** Optional alerts.in.ua details, available after the first successful read. */
    val detail: Flow<ua.olex.alerts.model.AlertDetail?> = dao.observeAir(DETAIL).distinctUntilChanged().map { row ->
        row?.let { runCatching { ua.olex.alerts.model.AlertDetail.of(decodeAlerts(it.payload), locations, Instant.ofEpochMilli(it.fetchedAt)) }.getOrNull() }
    }
    private var lastDetailAttempt: Instant? = null

    /** Reuse conditional responses within the freshness window. Detail failures keep the public reading intact. */
    private suspend fun readDetail(token: String, now: Instant, fresh: ua.olex.alerts.sources.ActiveAlertsFetch? = null, force: Boolean = false): List<ua.olex.alerts.model.CivilAlert>? {
        val previous = dao.air(DETAIL)
        fun current(row: AirRow?) = row?.takeIf { now.toEpochMilli() - it.fetchedAt in 0..60_000 }?.let { runCatching { decodeAlerts(it.payload) }.getOrNull() }
        if (fresh == null && (backoff.tokenPaused(now) || lastDetailAttempt?.let { now >= it && now < it.plusSeconds(if (force) 5 else 25) } == true)) return current(previous)
        lastDetailAttempt = now
        return try {
            android.util.Log.i("AlertsPoll", "detail request")
            val response = fresh ?: withContext(Dispatchers.IO) { air.activeDetail(token, previous?.lastModified) }
            val alerts = response.alerts
            if (alerts == null) {
                // 304: the list has not changed since the saved one, which is therefore current.
                val kept = previous ?: return null
                dao.saveAir(kept.copy(fetchedAt = now.toEpochMilli()))
                decodeAlerts(kept.payload)
            } else {
                dao.saveAir(AirRow(DETAIL, encodeAlerts(alerts), now.toEpochMilli(), response.lastModified))
                alerts
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (error is SourceHttpException && error.status == 429) backoff.pauseToken(now, error.retryAfterSeconds)
            android.util.Log.i("AlertsPoll", "detail unavailable: " + error.javaClass.simpleName)
            null
        }
    }

    fun history(oblastUid: String): Flow<AlertHistory?> =
        dao.observeAir("history:$oblastUid").distinctUntilChanged().map { it?.let(::decodeHistory) }

    /** Small things the app keeps for itself, such as what this phone has observed. */
    suspend fun note(key: String): String? = dao.air("note:$key")?.payload
    suspend fun putNote(key: String, payload: String) = dao.saveAir(AirRow("note:$key", payload, Instant.now().toEpochMilli(), null))
    fun noteFlow(key: String): Flow<String?> = dao.observeAir("note:$key").map { it?.payload }.distinctUntilChanged()

    /** Ukrenergo's latest findings, newest reading kept for two days. Empty until the first successful read. */
    val grid: Flow<List<ua.olex.alerts.model.GridEvent>> = dao.observeAir("note:grid").distinctUntilChanged().map { row -> row?.let { decodeGrid(it.payload) }.orEmpty() }

    private val reportLock = Mutex()
    private val reportState = MutableStateFlow(ReportSnapshot())
    val reports = reportState.asStateFlow()
    private var lastThreats: Instant? = null

    /** Keep public reports separate from civil alert status. */
    suspend fun refreshThreats() = reportLock.withLock {
        val now = Instant.now()
        if (lastThreats?.let { !now.isBefore(it) && now < it.plusSeconds(5) } == true) return@withLock
        val previous = reportState.value
        val next = try {
            val feed = withContext(Dispatchers.IO) { readRelayTargets() }
            val age = Duration.between(feed.generated, Instant.now()).seconds
            require(age in -30..120 && feed.answering in 1..feed.channels)
            require(previous.readAt == null || !feed.generated.isBefore(previous.readAt) || !previous.current(now))
            // A rollback to relay v1 still has its own attribution and rules.
            ReportSnapshot(items = feed.threats, readAt = feed.generated, neptun = feed.neptun,
                channels = if (feed.neptun) null else feed.channels to feed.answering)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            previous.unavailable()
        }
        lastThreats = now
        reportState.value = next
    }

    /** The schedule the relay read from the operator's page, or null when it has none fresh for today or cannot be reached. */
    private suspend fun relaySchedule(today: LocalDate): List<ScheduleDay>? = try {
        withContext(Dispatchers.IO) {
            val connection = java.net.URL(ua.olex.alerts.sources.RelaySchedule.URL).openConnection() as javax.net.ssl.HttpsURLConnection
            connection.connectTimeout = 6000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                if (connection.responseCode != 200) null
                else ua.olex.alerts.sources.RelaySchedule.parse(
                    connection.inputStream.use { it.readNBytes(256 * 1024) }.toString(Charsets.UTF_8), today, Instant.now())
            } finally { connection.disconnect() }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }

    /** Missing relay health disables both push shortcuts. */
    suspend fun relayHealth(now: Instant = Instant.now()): RelayHealth = try {
        withContext(Dispatchers.IO) {
            val connection = java.net.URL(RELAY_HEALTH).openConnection() as javax.net.ssl.HttpsURLConnection
            connection.connectTimeout = 6000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                check(connection.responseCode == 200)
                parseRelayHealth(connection.inputStream.use { it.readNBytes(16 * 1024) }.toString(Charsets.UTF_8), now)
            } finally { connection.disconnect() }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        RelayHealth(alerts = false, outages = false)
    }

    /** The relay's targets.json, over the same pinned connection as the map replay. */
    private fun readRelayTargets(): ua.olex.alerts.sources.RelayTargetFeed {
        val connection = java.net.URL(ua.olex.alerts.sources.RelayTargets.URL).openConnection() as javax.net.ssl.HttpsURLConnection
        connection.connectTimeout = 6000
        connection.readTimeout = 8000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        try {
            check(connection.responseCode == 200)
            val bytes = connection.inputStream.use { it.readNBytes(2 * 1024 * 1024 + 1) }
            require(bytes.size <= 2 * 1024 * 1024)
            return ua.olex.alerts.sources.RelayTargets.parse(bytes.toString(Charsets.UTF_8))
        } finally { connection.disconnect() }
    }

    /** Reads Ukrenergo's channel, at most every 20 minutes. Returns the findings that were not known before, or null if nothing was read. */
    suspend fun refreshGrid(force: Boolean = false): List<ua.olex.alerts.model.GridEvent>? = try {
        val previous = dao.air("note:grid")
        val now = Instant.now()
        // A push from the relay says the channel has news: read at once (still not twice within a minute).
        if (previous != null && now.toEpochMilli() - previous.fetchedAt in 0..(if (force) 60_000 else 1_200_000)) null
        else {
            android.util.Log.i("AlertsPoll", "grid request")
            val events = GridParser.parse(withContext(Dispatchers.IO) { TelegramChannel("ukrenergo").latest() })
                .filter { it.at > now.minus(Duration.ofDays(2)) }
            dao.saveAir(AirRow("note:grid", encodeGrid(events), now.toEpochMilli(), null))
            val known = previous?.let { decodeGrid(it.payload) }.orEmpty().map { it.id }.toSet()
            events.filter { it.id !in known }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }

    suspend fun updateToken(token: String?) = airLock.withLock {
        preferences.setToken(token)
        dao.clearAir()
        lastAirAttempt = null
        lastDetailAttempt = null
        historyStatus.value = SourceStatus.CHECKING
        alertStatus.value = SourceStatus.CHECKING
    }

    /**
     * Merge active alerts from the available civil sources. A push may shorten the polling delay; it passes [after], the time it
     * arrived, so that only a read begun since then counts as its own.
     */
    suspend fun refreshAir(force: Boolean = false, after: Instant? = null): Pair<AirSnapshot?, AirSnapshot>? = airLock.withLock {
        val now = Instant.now()
        if (airCoalesced(lastAirAttempt, now, force, after)) {
            android.util.Log.i("AlertsPoll", "air check coalesced")
            return@withLock null
        }
        try {
            // A token that can no longer be decrypted (Android dropped the Keystore key) must not stop the public feed,
            // which needs none: read without it, as if no token were saved.
            val token = try {
                preferences.token()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                android.util.Log.w("AlertsPoll", "saved token unreadable: " + error.javaClass.simpleName)
                null
            }
            lastAirAttempt = now
            android.util.Log.i("AlertsPoll", "air request")
            val previous = dao.air(CURRENT)
            // CURRENT can also contain supplemental alerts.
            val previousFeed = dao.air(PUBLIC) ?: previous
            // Reusing the fallback timestamp for the public feed could cause an incorrect 304.
            var fallbackDetail: ua.olex.alerts.sources.ActiveAlertsFetch? = null
            val response = withContext(Dispatchers.IO) {
                try {
                    if (backoff.publicPaused(now)) throw SourceHttpException(429, null)
                    val fresh = try {
                        feed.current(previousFeed?.lastModified)
                    } catch (error: SourceHttpException) {
                        if (error.status == 429) backoff.pausePublic(now, error.retryAfterSeconds)
                        throw error
                    }
                    if (fresh == null) Reading(null, null, previousFeed?.lastModified)
                    else Reading(fresh.oblasts.mapValues { it.value.state }, fresh.raions, fresh.lastModified, fresh.oblasts.mapNotNull { (k, v) -> v.level?.let { k to it } }.toMap())
                } catch (error: Exception) {
                    if (error is CancellationException || token == null || backoff.tokenPaused(now)) throw error
                    val active = try {
                        air.activeDetail(token, null)
                    } catch (failure: SourceHttpException) {
                        if (failure.status == 429) backoff.pauseToken(now, failure.retryAfterSeconds)
                        throw failure
                    }
                    fallbackDetail = active
                    readingOf(checkNotNull(active.alerts) { "No fallback snapshot" }, locations)
                }
            }
            val payload = response.oblasts?.let { current ->
                JSONObject().apply {
                    current.forEach { (id, state) -> put(id, state.name) }
                    response.levels.forEach { (id, level) -> put(LEVEL_PREFIX + id, level.name) }
                    response.raions?.let { raions ->
                        put(RAIONS_KNOWN, AirAlertState.NO_ALERT_REPORTED.name)
                        raions.forEach { (key, raion) ->
                            if (raion.active) put(RAION_PREFIX + key, (raion.since?.toEpochMilli() ?: 0L).toString())
                            if (raion.active) raion.level?.let { put(LEVEL_PREFIX + key, it.name) }
                        }
                    }
                }.toString()
            } ?: checkNotNull(previousFeed?.payload) { "Missing cached alert response." }
            val fromFeed = fallbackDetail == null
            val api = if (token != null) readDetail(token, now, fallbackDetail, force) else null
            val shown = if (fromFeed && api != null) withAlertsInUa(payload, readingOf(api, locations)) else payload
            if (fromFeed) dao.saveAir(AirRow(PUBLIC, payload, Instant.now().toEpochMilli(), response.lastModified))
            val provider = when {
                !fromFeed -> CivilProvider.ALERTS_IN_UA
                api != null -> CivilProvider.BOTH
                else -> CivilProvider.PUBLIC
            }
            val saved = AirRow(CURRENT, JSONObject(shown).put(PROVIDER, provider.name).toString(),
                Instant.now().toEpochMilli(), if (fromFeed) response.lastModified else null)
            dao.saveAir(saved)
            alertStatus.value = SourceStatus.AVAILABLE
            lastAirSuccess = now
            previous?.toSnapshot() to saved.toSnapshot()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            alertStatus.value = when ((error as? SourceHttpException)?.status) {
                401 -> SourceStatus.UNAUTHORIZED
                429 -> SourceStatus.RATE_LIMITED
                else -> SourceStatus.UNAVAILABLE
            }
            null
        }
    }

    suspend fun refreshHistory(oblastUid: String): Boolean = airLock.withLock {
        val now = Instant.now()
        val key = "history:$oblastUid"
        val previous = dao.air(key)
        if (previous != null && now.toEpochMilli() - previous.fetchedAt in 0..3_600_000) {
            historyStatus.value = SourceStatus.AVAILABLE
            return@withLock true
        }
        if (backoff.tokenPaused(now)) {
            historyStatus.value = SourceStatus.RATE_LIMITED
            return@withLock false
        }
        try {
            val token = preferences.token() ?: run {
                historyStatus.value = SourceStatus.NO_TOKEN
                return@withLock false
            }
            val records = withContext(Dispatchers.IO) { air.history(token, oblastUid) }
            dao.saveAir(AirRow(key, encodeHistory(records), now.toEpochMilli(), null))
            historyStatus.value = SourceStatus.AVAILABLE
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            historyStatus.value = when {
                error is SourceHttpException && error.status == 429 -> {
                    backoff.pauseToken(now, error.retryAfterSeconds)
                    SourceStatus.RATE_LIMITED
                }
                error is SourceHttpException && error.status == 401 -> SourceStatus.UNAUTHORIZED
                else -> SourceStatus.UNAVAILABLE
            }
            false
        }
    }

    private companion object {
        const val CURRENT = "current"
        /** The public feed's own last answer, for its If-Modified-Since; CURRENT adds alerts.in.ua's alerts to it. */
        const val PUBLIC = "public"
        const val DETAIL = "detail"
        @Volatile var instance: AlertsRepository? = null
    }

    object Provider {
        fun get(context: Context): AlertsRepository = instance ?: synchronized(this) {
            instance ?: AlertsRepository(context.applicationContext).also { instance = it }
        }
    }
}

/**
 * Whether a read asked for at [now] can be skipped because of the one begun at [last]. A push's read ([after] is when the push
 * arrived) is skipped only when a read began after the push: an older read, even a second ago, may predate the change it reports.
 * Other reads keep the window of 5 s (forced) or 30 s.
 */
internal fun airCoalesced(last: Instant?, now: Instant, force: Boolean, after: Instant?): Boolean {
    if (last == null || now < last) return false
    if (after != null) return !last.isBefore(after)
    return now < last.plusSeconds(if (force) 5 else 30)
}

internal fun revisionRow(old: ScheduleRow?, row: ScheduleRow): AirRow? {
    val date = LocalDate.parse(row.date)
    val before = old?.let { mergeOutages(decodeIntervals(it.intervals)) }
    val after = mergeOutages(decodeIntervals(row.intervals))
    if (before == after) return null
    val payload = JSONArray().put(row.date).put(row.queue).put(encodeIntervals(after))
    if (before != null) payload.put(encodeIntervals(before))
    return AirRow("note:revision:${date.toEpochDay() % 2}:${row.queue}", payload.toString(), row.fetchedAt, null)
}

internal fun withRevisions(rows: List<ScheduleRow>, notes: List<AirRow>): List<QueueSchedule> {
    val byKey = notes.associateBy { it.key }
    return selectSchedules(rows).map { row ->
        if (row.manual) return@map row
        val note = byKey["note:revision:${row.date.toEpochDay() % 2}:${row.queue}"] ?: return@map row
        // The two Room flows may emit in either order. Never pair different publications.
        val revision = runCatching {
            val data = JSONArray(note.payload)
            if (data.getString(0) != row.date.toString() || data.getString(1) != row.queue.toString() ||
                decodeIntervals(data.getString(2)) != mergeOutages(row.intervals) || note.fetchedAt > row.fetchedAt.toEpochMilli()) null
            else ScheduleRevision(Instant.ofEpochMilli(note.fetchedAt), if (data.length() < 4) null else decodeIntervals(data.getString(3)))
        }.getOrNull()
        row.copy(revision = revision)
    }
}

private fun selectSchedules(rows: List<ScheduleRow>): List<QueueSchedule> =
    rows.groupBy { it.date to it.queue }.values.map { choices ->
        val row = choices.firstOrNull { it.manual } ?: choices.single()
        QueueSchedule(LocalDate.parse(row.date), requireNotNull(QueueId.parse(row.queue)),
            decodeIntervals(row.intervals), Instant.ofEpochMilli(row.fetchedAt), row.manual)
    }

private fun encodeIntervals(intervals: List<OutageInterval>): String = JSONArray().apply {
    intervals.forEach { item -> put(JSONArray().put(item.start.toEpochMilli()).put(item.end.toEpochMilli()).put(item.kind.name)) }
}.toString()

private fun decodeIntervals(encoded: String): List<OutageInterval> = JSONArray(encoded).let { array ->
    List(array.length()) { index ->
        val row = array.getJSONArray(index)
        OutageInterval(Instant.ofEpochMilli(row.getLong(0)), Instant.ofEpochMilli(row.getLong(1)),
            OutageKind.valueOf(row.getString(2)))
    }
}

/** How long a published schedule stays on the phone: the statistics are made from these. */
private const val KEEP_DAYS = 730L

/**
 * Whether the relay's alert pushes can be relied on: its loop ran in the last three minutes and one of its sources answered in the
 * last three. The relay leaves a source out once it is 90 s silent (RegionalCollector.kt), so with ten minutes here the phone kept
 * trusting pushes that could no longer come.
 */
internal fun relayAlertsHealthy(generatedMillis: Long, heardMillis: Long, now: Instant): Boolean =
    Duration.between(Instant.ofEpochMilli(generatedMillis), now).abs() <= Duration.ofMinutes(3) &&
        Duration.between(Instant.ofEpochMilli(heardMillis), now).abs() <= Duration.ofMinutes(3)

/** What the relay's heartbeat says: the alert pushes work, and the outage watch (schedule and Ukrenergo) works too. */
data class RelayHealth(
    val alerts: Boolean, val outages: Boolean,
    /** What the relay itself says is wrong, by name; null when it could not say (no answer, an old heartbeat, an older relay). */
    val problems: Map<String, RelayProblem>? = null,
)

/** A problem the relay reports in health.json (relay/civil_push.py): since when, and for Telegram how many channels answer and how many it refuses. */
data class RelayProblem(val since: Instant, val answering: Int? = null, val channels: Int? = null, val refused: Int? = null)

/** health.json as [now] sees it. An old file says nothing about now, so its problems are left out. */
fun parseRelayHealth(text: String, now: Instant): RelayHealth {
    val json = JSONObject(text)
    require(json.getInt("version") == 1)
    val sources = json.getJSONObject("sources")
    val heard = sources.keys().asSequence().maxOfOrNull { sources.getLong(it) } ?: 0L
    val generated = json.getLong("generated")
    val alerts = relayAlertsHealthy(generated, heard, now)
    val outages = alerts && json.optLong("outages", 0L).let { it > 0 && Duration.between(Instant.ofEpochMilli(it), now).abs() <= Duration.ofMinutes(15) }
    val current = Duration.between(Instant.ofEpochMilli(generated), now).abs() <= Duration.ofMinutes(3)
    val problems = json.optJSONObject("problems")?.takeIf { current }?.let { all ->
        all.keys().asSequence().associateWith { name ->
            val problem = all.getJSONObject(name)
            fun number(key: String) = if (problem.has(key)) problem.getInt(key) else null
            RelayProblem(Instant.ofEpochMilli(problem.getLong("since")), number("answering"), number("channels"), number("refused"))
        }
    }
    return RelayHealth(alerts, outages, problems)
}

/** The relay's heartbeat (relay/civil_push.py), on the pinned address of replay_network_security.xml. */
private const val RELAY_HEALTH = "https://92.5.67.232/civil/health.json"

private const val RAION_PREFIX = "r:"
private const val RAIONS_KNOWN = "r:known"
private const val LEVEL_PREFIX = "l:"

private const val PROVIDER = "provider"

internal fun AirRow.toSnapshot(): AirSnapshot {
    val json = JSONObject(payload)
    val keys = json.keys().asSequence().toList()
    val oblasts = keys.filterNot { it == PROVIDER || it.startsWith(RAION_PREFIX) || it.startsWith(LEVEL_PREFIX) }.associateWith { AirAlertState.valueOf(json.getString(it)) }
    val levels = keys.filter { it.startsWith(LEVEL_PREFIX) }.mapNotNull { k ->
        runCatching { ua.olex.alerts.model.AirAlertLevel.valueOf(json.getString(k)) }.getOrNull()?.let { k.removePrefix(LEVEL_PREFIX) to it } }.toMap()
    val raions = if (RAIONS_KNOWN !in keys) null else keys.filter { it.startsWith(RAION_PREFIX) && it != RAIONS_KNOWN }
        .associate { it.removePrefix(RAION_PREFIX) to json.getString(it).toLong().takeIf { millis -> millis > 0 }?.let(Instant::ofEpochMilli) }
    val provider = CivilProvider.entries.find { it.name == json.optString(PROVIDER) }
    return AirSnapshot(oblasts, Instant.ofEpochMilli(fetchedAt), raions, levels, provider)
}

private fun encodeGrid(events: List<ua.olex.alerts.model.GridEvent>): String = JSONArray().apply {
    events.forEach { e ->
        put(JSONArray().put(e.id).put(e.at.toEpochMilli()).put(e.kind.name).put(JSONArray(e.regions.toList())).put(e.queuesFrom ?: JSONObject.NULL)
            .put(e.queuesTo ?: JSONObject.NULL).put(e.date?.toString() ?: JSONObject.NULL).put(e.headline))
    }
}.toString()

private fun decodeGrid(payload: String): List<ua.olex.alerts.model.GridEvent> = runCatching {
    JSONArray(payload).let { a ->
        List(a.length()) { i ->
            val v = a.getJSONArray(i)
            ua.olex.alerts.model.GridEvent(v.getString(0), Instant.ofEpochMilli(v.getLong(1)), ua.olex.alerts.model.GridKind.valueOf(v.getString(2)),
                v.getJSONArray(3).let { r -> List(r.length()) { r.getString(it) }.toSet() }, v.optDouble(4).takeUnless { v.isNull(4) },
                v.optDouble(5).takeUnless { v.isNull(5) }, v.optString(6).takeUnless { v.isNull(6) }?.let(LocalDate::parse), v.getString(7))
        }
    }
}.getOrDefault(emptyList())

private fun encodeHistory(periods: List<AirAlertPeriod>): String = JSONArray().apply {
    periods.forEach { item ->
        put(JSONArray().put(item.id).put(item.oblastUid).put(item.locationUid).put(item.startedAt.toEpochMilli())
            .put(item.finishedAt?.toEpochMilli()).put(item.level?.name))
    }
}.toString()

private fun decodeHistory(row: AirRow): AlertHistory {
    val array = JSONArray(row.payload)
    return AlertHistory(List(array.length()) { index ->
        val value = array.getJSONArray(index)
        AirAlertPeriod(value.getString(0), if (value.isNull(1)) null else value.getString(1), value.getString(2),
            Instant.ofEpochMilli(value.getLong(3)), if (value.isNull(4)) null else Instant.ofEpochMilli(value.getLong(4)),
            if (value.isNull(5)) null else AirAlertLevel.valueOf(value.getString(5)))
    }, Instant.ofEpochMilli(row.fetchedAt))
}

fun List<QueueSchedule>.toDays(): List<ScheduleDay> =
    groupBy(QueueSchedule::date).map { (date, rows) -> ScheduleDay(date, rows.associate { it.queue to it.intervals }) }

/** The active alerts as the phone keeps them between reads: only what the map uses, in a compact array per alert. */
private fun encodeAlerts(alerts: List<ua.olex.alerts.model.CivilAlert>): String = JSONArray().apply {
    alerts.forEach { a ->
        put(JSONArray().put(a.id).put(a.kind.api).put(a.locationUid).put(a.locationKind?.name ?: JSONObject.NULL).put(a.oblastUid ?: JSONObject.NULL)
            .put(a.startedAt.toEpochMilli()).put(a.level?.name ?: JSONObject.NULL)
            .put(JSONArray().apply { a.causes.forEach { c -> put(JSONArray().put(c.cause.api).put(c.since.toEpochMilli())) } })
            .put(a.notes ?: JSONObject.NULL))
    }
}.toString()

private fun decodeAlerts(payload: String): List<ua.olex.alerts.model.CivilAlert> = JSONArray(payload).let { array ->
    List(array.length()) { i ->
        val v = array.getJSONArray(i)
        val causes = v.getJSONArray(7)
        ua.olex.alerts.model.CivilAlert(v.getString(0), ua.olex.alerts.model.AlertKind.of(v.getString(1)) ?: ua.olex.alerts.model.AlertKind.AIR, v.getString(2),
            if (v.isNull(3)) null else ua.olex.alerts.model.LocationKind.valueOf(v.getString(3)), if (v.isNull(4)) null else v.getString(4),
            Instant.ofEpochMilli(v.getLong(5)), if (v.isNull(6)) null else AirAlertLevel.valueOf(v.getString(6)),
            List(causes.length()) { j -> causes.getJSONArray(j).let { c -> ua.olex.alerts.model.CauseSince(ua.olex.alerts.model.AlertCause.of(c.getString(0)), Instant.ofEpochMilli(c.getLong(1))) } },
            if (v.isNull(8)) null else v.getString(8))
    }
}

internal class Reading(val oblasts: Map<String, AirAlertState>?, val raions: Map<String, ua.olex.alerts.model.RaionAlert>?, val lastModified: String?,
    val levels: Map<String, ua.olex.alerts.model.AirAlertLevel> = emptyMap())

/**
 * The feed's reading [payload] with alerts.in.ua's on top: an oblast or raion either source reports under alert is under alert. Where
 * the feed already has an alert, its start time and level stay; a raion only alerts.in.ua reports takes its start time.
 */
internal fun withAlertsInUa(payload: String, api: Reading): String {
    val json = JSONObject(payload)
    fun rank(state: AirAlertState?) = when (state) { AirAlertState.ACTIVE -> 2; AirAlertState.PARTIAL -> 1; else -> 0 }
    api.oblasts?.forEach { (uid, state) ->
        val feed = runCatching { AirAlertState.valueOf(json.optString(uid)) }.getOrNull()
        if (rank(state) > rank(feed)) {
            json.put(uid, state.name)
            api.levels[uid]?.let { if (!json.has(LEVEL_PREFIX + uid)) json.put(LEVEL_PREFIX + uid, it.name) }
        }
    }
    if (json.has(RAIONS_KNOWN)) api.raions?.forEach { (key, raion) ->
        if (raion.active && !json.has(RAION_PREFIX + key)) {
            json.put(RAION_PREFIX + key, (raion.since?.toEpochMilli() ?: 0L).toString())
            raion.level?.let { json.put(LEVEL_PREFIX + key, it.name) }
        }
    }
    return json.toString()
}

/**
 * The map from alerts.in.ua's list alone: an oblast-wide air raid makes the oblast active; one on a raion makes that raion active and
 * the oblast partial; one on a hromada makes the oblast partial (the raion keeps its own state: a village is not the whole raion).
 */
internal fun readingOf(alerts: List<ua.olex.alerts.model.CivilAlert>, locations: ua.olex.alerts.model.AlertLocations): Reading {
    val states = ua.olex.alerts.sources.AlertsInUaParser.oblastUids.associateWith { AirAlertState.NO_ALERT_REPORTED }.toMutableMap()
    val raions = HashMap<String, ua.olex.alerts.model.RaionAlert>()
    val levels = HashMap<String, ua.olex.alerts.model.AirAlertLevel>()
    for (a in alerts.filter { it.kind == ua.olex.alerts.model.AlertKind.AIR }) {
        val place = locations[a.locationUid] ?: continue
        when (place.kind) {
            ua.olex.alerts.model.LocationKind.OBLAST -> { states[place.oblastUid] = AirAlertState.ACTIVE; a.level?.let { levels[place.oblastUid] = it } }
            ua.olex.alerts.model.LocationKind.RAION -> {
                raions[place.mapKey] = ua.olex.alerts.model.RaionAlert(true, a.startedAt, a.level)
                if (states[place.oblastUid] != AirAlertState.ACTIVE) states[place.oblastUid] = AirAlertState.PARTIAL
            }
            ua.olex.alerts.model.LocationKind.HROMADA -> if (states[place.oblastUid] != AirAlertState.ACTIVE) states[place.oblastUid] = AirAlertState.PARTIAL
        }
    }
    return Reading(states, raions, null, levels)
}

