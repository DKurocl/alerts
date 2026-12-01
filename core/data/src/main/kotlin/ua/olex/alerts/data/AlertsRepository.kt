package ua.olex.alerts.data

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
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
import ua.olex.alerts.sources.AirAlertFetch
import ua.olex.alerts.sources.AlertsInUaSource
import ua.olex.alerts.sources.HoeOutageSource
import ua.olex.alerts.sources.SourceHttpException
import ua.olex.alerts.sources.UbillingAlertSource
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

data class QueueSchedule(
    val date: LocalDate,
    val queue: QueueId,
    val intervals: List<OutageInterval>,
    val fetchedAt: Instant,
    val manual: Boolean,
)

data class AirSnapshot(val states: Map<String, AirAlertState>, val checkedAt: Instant) {
    fun isFresh(now: Instant, mode: PollMode): Boolean =
        now >= checkedAt && Duration.between(checkedAt, now) <=
            if (mode == PollMode.SAVER) Duration.ofMinutes(20) else Duration.ofMinutes(2)
}

data class AlertHistory(val periods: List<AirAlertPeriod>, val fetchedAt: Instant)

enum class SourceStatus { NO_TOKEN, CHECKING, AVAILABLE, UNAVAILABLE, UNAUTHORIZED, RATE_LIMITED }

class AlertsRepository private constructor(context: Context) {
    private val dao = Room.databaseBuilder(context, AlertsDatabase::class.java, "alerts.db").build().alerts()
    val preferences = AlertPreferences(context)
    private val outages = HoeOutageSource()
    private val air = AlertsInUaSource()
    private val keyless = UbillingAlertSource()
    private val scheduleLock = Mutex()
    private val airLock = Mutex()
    val scheduleStatus = MutableStateFlow(SourceStatus.CHECKING)
    val alertStatus = MutableStateFlow(SourceStatus.CHECKING)
    /** When air data last arrived in this process, for the Live mode watchdog. */
    var lastAirSuccess: Instant? = null
        private set
    private var lastAirAttempt: Instant? = null
    private var retryAirAfter: Instant? = null

    fun schedules(today: LocalDate): Flow<List<QueueSchedule>> =
        dao.observeSchedule(today.minusDays(1).toString(), today.plusDays(1).toString()).map(::selectSchedules)

    /** Every stored schedule of the last 30 days up to today, for the History page. */
    fun scheduleHistory(today: LocalDate): Flow<List<QueueSchedule>> =
        dao.observeSchedule(today.minusDays(30).toString(), today.toString()).map(::selectSchedules)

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
            val days = withContext(Dispatchers.IO) { outages.schedule(today) }
            val now = Instant.now().toEpochMilli()
            dao.saveSchedule(days.flatMap { day ->
                day.queues.map { (queue, intervals) ->
                    ScheduleRow(day.date.toString(), queue.toString(), false, encodeIntervals(intervals), now)
                }
            })
            dao.trimSchedules(today.minusDays(30).toString())
            scheduleStatus.value = SourceStatus.AVAILABLE
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            scheduleStatus.value = SourceStatus.UNAVAILABLE
            false
        }
    }

    val currentAir: Flow<AirSnapshot?> = dao.observeAir(CURRENT).map { it?.toSnapshot() }

    fun history(oblastUid: String): Flow<AlertHistory?> =
        dao.observeAir("history:$oblastUid").map { it?.let(::decodeHistory) }

    suspend fun updateToken(token: String?) = airLock.withLock {
        preferences.setToken(token)
        dao.clearAir()
        lastAirAttempt = null
        retryAirAfter = null
        alertStatus.value = SourceStatus.CHECKING
    }

    suspend fun refreshAir(): Pair<AirSnapshot?, AirSnapshot>? = airLock.withLock {
        val now = Instant.now()
        if (retryAirAfter?.let { now < it } == true || lastAirAttempt?.let { now < it.plusSeconds(30) } == true) {
            return@withLock null
        }
        try {
            val token = preferences.token()
            lastAirAttempt = now
            android.util.Log.i("AlertsPoll", "air request")
            val previous = dao.air(CURRENT)
            // With the owner's token, alerts.in.ua (partial alerts, history); without it, the keyless public feed.
            val response = withContext(Dispatchers.IO) {
                if (token != null) air.current(token, previous?.lastModified)
                else AirAlertFetch(keyless.current(), null)
            }
            val payload = response.states?.let { current ->
                JSONObject().apply { current.forEach { (id, alert) -> put(id, alert.state.name) } }.toString()
            } ?: checkNotNull(previous?.payload) { "Missing cached alert response." }
            val saved = AirRow(CURRENT, payload, Instant.now().toEpochMilli(), response.lastModified)
            dao.saveAir(saved)
            alertStatus.value = SourceStatus.AVAILABLE
            lastAirSuccess = now
            previous?.toSnapshot() to saved.toSnapshot()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            alertStatus.value = when ((error as? SourceHttpException)?.status) {
                401 -> SourceStatus.UNAUTHORIZED
                429 -> {
                    retryAirAfter = now.plusSeconds((error as SourceHttpException).retryAfterSeconds
                        ?.coerceIn(30, 3600) ?: 60)
                    SourceStatus.RATE_LIMITED
                }
                else -> SourceStatus.UNAVAILABLE
            }
            null
        }
    }

    suspend fun refreshHistory(oblastUid: String): Boolean = airLock.withLock {
        val now = Instant.now()
        val key = "history:$oblastUid"
        val previous = dao.air(key)
        if (previous != null && now.toEpochMilli() - previous.fetchedAt in 0..3_600_000) return@withLock true
        if (retryAirAfter?.let { now < it } == true) return@withLock false
        try {
            val token = preferences.token() ?: return@withLock false
            val records = withContext(Dispatchers.IO) { air.history(token, oblastUid) }
            dao.saveAir(AirRow(key, encodeHistory(records), now.toEpochMilli(), null))
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (error is SourceHttpException && error.status == 429) {
                retryAirAfter = now.plusSeconds(error.retryAfterSeconds?.coerceIn(30, 3600) ?: 60)
            }
            false
        }
    }

    private companion object {
        const val CURRENT = "current"
        @Volatile var instance: AlertsRepository? = null
    }

    object Provider {
        fun get(context: Context): AlertsRepository = instance ?: synchronized(this) {
            instance ?: AlertsRepository(context.applicationContext).also { instance = it }
        }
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

private fun AirRow.toSnapshot(): AirSnapshot {
    val json = JSONObject(payload)
    return AirSnapshot(json.keys().asSequence().associateWith { AirAlertState.valueOf(json.getString(it)) },
        Instant.ofEpochMilli(fetchedAt))
}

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
