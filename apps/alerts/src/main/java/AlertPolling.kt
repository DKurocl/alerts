package ua.olex.alerts

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.model.scheduleChange
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

internal object AlertPolling {
    private const val SAVER_NAME = "alerts-saver"

    suspend fun restoreMode(context: Context) {
        val repository = AlertsRepository.Provider.get(context)
        val mode = repository.preferences.snapshot().mode
        try {
            applyMode(context, mode)
        } catch (error: android.app.ForegroundServiceStartNotAllowedException) {
            android.util.Log.w("AlertsPoll", "Android deferred monitoring until the app is visible", error)
        }
        // After the mode is running, never before it: subscribing again costs nothing and heals a subscription lost with a new FCM
        // token or a cleared Play services cache.
        if (PushTopic.wanted(mode)) PushTopic.subscribe(repository, waitMillis = 8_000)
    }

    fun applyMode(context: Context, mode: PollMode) {
        val live = Intent(context, LiveAlertService::class.java)
        val work = WorkManager.getInstance(context)
        if (mode == PollMode.LIVE) context.startForegroundService(live)
        if (mode == PollMode.SAVER || mode == PollMode.PUSH) {
            val request = PeriodicWorkRequestBuilder<SaverAlertWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(SAVER_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            work.cancelUniqueWork(SAVER_NAME)
        }
    }

    suspend fun refresh(context: Context, refreshSchedule: Boolean, refreshAir: Boolean = true, forceGrid: Boolean = false) {
        val repository = AlertsRepository.Provider.get(context)
        if (refreshAir) refreshAir(context, repository)
        if (refreshSchedule) {
            val today = java.time.LocalDate.now(outageZone)
            val queue = repository.preferences.snapshot().queue
            val before = repository.scheduleNow(today)
            val read = repository.refreshSchedule(today)
            if (read) repository.putNote(SCHEDULE_READ, java.time.Instant.now().toEpochMilli().toString())
            if (read && queue != null && before.isNotEmpty()) {
                val after = repository.scheduleNow(today)
                for (date in listOf(today, today.plusDays(1))) {
                    val old = before.firstOrNull { it.date == date && it.queue == queue }
                    val new = after.firstOrNull { it.date == date && it.queue == queue }
                    val change = scheduleChange(old?.intervals, new?.intervals) ?: continue
                    val windows = mergeOutages(new!!.intervals).filter { it.kind == OutageKind.PLANNED }.sortedBy { it.start }.map { it.label(date) }
                    AlertNotifications(context).schedule(date, today, change, queue.toString(), windows)
                }
            }
            OutageAlarms(context).reschedule()
            repository.refreshGrid(forceGrid)?.let { fresh -> gridNotices(context, repository, fresh) }
            AlertSurfaces.refresh(context)
        }
    }

    /**
     * Pushes and widget taps request an early check. The repository still coalesces reads and respects backoff. A push passes [after],
     * when it arrived: only a read that began after that can stand in for its own.
     */
    suspend fun refreshAir(context: Context, repository: AlertsRepository, force: Boolean = false, syncSurfaces: Boolean = false,
                           after: Instant? = null): Boolean? {
        val wasUnavailable = repository.alertStatus.value.civilReadFailed
        val result = repository.refreshAir(force, after)
        if (result == null) {
            // A failed read makes even a recent cache uncertain. A coalesced read changes nothing.
            if (syncSurfaces || (!wasUnavailable && repository.alertStatus.value.civilReadFailed)) AlertSurfaces.refresh(context)
            return null
        }
        val (previous, current) = result
        val prefs = repository.preferences.snapshot()
        val value = current.home(prefs.raion, prefs.nearbyFull)
        val baselineMode = baselineMode(prefs.mode)
        val recentBaseline = previous?.isFresh(current.checkedAt, baselineMode) == true
        val prior = previous?.home(prefs.raion, prefs.nearbyFull)
        val where = if (prior == AirAlertState.ACTIVE && value != AirAlertState.ACTIVE) "${prefs.raion.raionShort()} raion"
            else if (current.states[HOME_OBLAST] == AirAlertState.ACTIVE || current.raionActive("$HOME_OBLAST/${prefs.raion}") == null) "Khmelnytskyi oblast"
            else if (current.raionActive("$HOME_OBLAST/${prefs.raion}") == false) current.homeRaions().joinToString(", ") { it.raionShort() } + " raion"
            else "${prefs.raion.raionShort()} raion"
        val nearby = current.homeRaions().filter { it != prefs.raion }
        val previousNearby = previous?.homeRaions().orEmpty().filter { it != prefs.raion }
        AlertNotifications(context).air(prior, value, prefs.alarmStream, where, nearby,
            recentBaseline = recentBaseline, monitoring = prefs.mode != PollMode.OFF, previousNearby = previousNearby,
            since = current.activeRaions?.get("$HOME_OBLAST/${prefs.raion}"))
        if (prefs.neighbours) {
            val earlier = previous?.takeIf { it.isFresh(current.checkedAt, baselineMode) }?.states
            val started = NEIGHBOURS.filter { uid -> earlier != null && earlier[uid].isAlert() == false && current.states[uid].isAlert() == true }
            if (started.isNotEmpty() && value.isAlert() != true) AlertNotifications(context).neighbours(started)
        }
        val homeKey = HOME_OBLAST + "/" + prefs.raion
        if (syncSurfaces || wasUnavailable || !recentBaseline || prior != value ||
            previous.levelOf(homeKey) != current.levelOf(homeKey) ||
            (value == AirAlertState.PARTIAL && previousNearby.size != nearby.size) ||
            previous.activeRaions?.get(homeKey) != current.activeRaions?.get(homeKey)) {
            AlertSurfaces.refresh(context)
        }
        if (previous?.copy(checkedAt = current.checkedAt) != current) CivilMapWidget.update(context)
        learn(context, repository, current, prefs.raion, value)
        // A relay change may precede the phone's public feed. Report whether it was visible on this read.
        return when {
            value == AirAlertState.UNKNOWN -> null
            prior == null || prior == AirAlertState.UNKNOWN -> value != AirAlertState.NO_ALERT_REPORTED
            else -> prior != value || previousNearby != nearby
        }
    }

    private suspend fun gridNotices(context: Context, repository: AlertsRepository, fresh: List<ua.olex.alerts.model.GridEvent>) {
        val today = java.time.LocalDate.now(outageZone)
        val notices = AlertNotifications(context)
        for (e in fresh.sortedBy { it.at }) {
            if (java.time.Duration.between(e.at, Instant.now()) > java.time.Duration.ofHours(6)) continue
            val date = e.date
            when {
                e.kind == ua.olex.alerts.model.GridKind.SCHEDULES && date != null && date >= today -> notices.grid("grid_schedules", 860,
                    when (date) {
                        today -> "Hourly outage schedules today"
                        today.plusDays(1) -> "Hourly outage schedules tomorrow"
                        else -> "Hourly outage schedules on " + date.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.ENGLISH))
                    },
                    "Ukrenergo: " + (e.queuesTo?.let { "up to ${if (it == it.toLong().toDouble()) it.toLong() else it} queues off at a time. " }.orEmpty()) + "Check your subqueue in Alerts.")
                e.kind == ua.olex.alerts.model.GridKind.EMERGENCY && KH_MELNYTSKA_UID in e.regions -> notices.grid("grid_emergency", 861, "Emergency outages in your oblast", "Hourly schedules do not apply until the grid recovers.")
                e.kind == ua.olex.alerts.model.GridKind.OUTAGES && KH_MELNYTSKA_UID in e.regions -> notices.grid("grid_emergency", 862, "Ukrenergo reports power cuts in your oblast", "Caused by attacks. Repairs follow when security allows.")
            }
        }
    }

    /**
     * How recent the last reading must be to compare a new one with it. Push mode's own reads are a 15-minute check plus the reads
     * pushes ask for, so its last reading is as old as Saver's: with Live's four minutes, an alert a push found was always shown as
     * "in effect" without its timer, and alerts starting in neighbouring oblasts were never told.
     */
    internal fun baselineMode(mode: PollMode): PollMode = if (mode == PollMode.PUSH) PollMode.SAVER else mode

    /** Live uses slower polling as a fallback only when the push subscription and heartbeat are healthy. */
    suspend fun pollDelay(context: Context, repository: AlertsRepository, settings: ua.olex.alerts.data.AlertSettings): Long {
        if (!settings.smartPolling) return 30_000
        val air = repository.currentAir.first() ?: return 30_000
        if (air.home(settings.raion, settings.nearbyFull) != AirAlertState.NO_ALERT_REPORTED) return 30_000
        val quiet = (NEIGHBOURS + ua.olex.alerts.model.OutlookModel.RING2).none { air.states[it].isAlert() != false }
        val calm = quiet && OutlookStore.get(context)?.forReading(air, settings.raion, ObservedStore.decode(repository.note(ObservedStore.KEY)))?.band == ua.olex.alerts.model.RiskBand.LOW
        return liveInterval(calm) { pushBacked(repository) }
    }

    /** 30 s unless [calm]; then 2 min when the relay's pushes back Live up, else 45 s. */
    internal suspend fun liveInterval(calm: Boolean, pushBacked: suspend () -> Boolean): Long =
        if (!calm) 30_000 else if (pushBacked()) 120_000 else 45_000

    /**
     * Whether the 15-minute check may leave the outage schedule and Ukrenergo to the relay: its outage watch is healthy, FCM confirmed the
     * topic, and the schedule was read within three hours (so a missed push costs at most that).
     */
    internal fun outagesCovered(health: ua.olex.alerts.data.RelayHealth?, subscribed: Boolean, lastReadMillis: Long, nowMillis: Long): Boolean =
        health?.outages == true && subscribed && nowMillis - lastReadMillis in 0 until Duration.ofHours(3).toMillis()

    @Volatile private var relayChecked: Pair<java.time.Instant, Boolean>? = null

    /** The relay's pushes reach this phone: a confirmed subscription and a healthy heartbeat, read at most every ten minutes. */
    private suspend fun pushBacked(repository: AlertsRepository, now: java.time.Instant = java.time.Instant.now()): Boolean {
        if (!PushTopic.subscribed(repository)) return false
        val known = relayChecked?.takeIf { Duration.between(it.first, now) < Duration.ofMinutes(10) }
        return known?.second ?: repository.relayHealth(now).alerts.also { relayChecked = now to it }
    }

    /** When the outage schedule was last read: the 15-minute check leaves it to the relay's pushes for up to three hours after that. */
    const val SCHEDULE_READ = "schedule_read_at"

    /** Keeps the phone's own record of alerts and how the forecasts turned out; every poll feeds it, so it learns without a server. */
    private suspend fun learn(context: Context, repository: AlertsRepository, reading: ua.olex.alerts.data.AirSnapshot, raion: String, home: AirAlertState) {
        val model = OutlookStore.get(context)
        // A read, a change and a write: polls from the service, the worker and the screen must not interleave, or one overwrites the other.
        learnLock.withLock {
            if (home != AirAlertState.UNKNOWN) {
                val before = ua.olex.alerts.model.OwnHistory.decode(repository.note(OWN_HISTORY))
                val after = before.update(reading.checkedAt.toEpochMilli(), home == AirAlertState.ACTIVE, reading.activeRaions?.get("$HOME_OBLAST/$raion")?.toEpochMilli())
                if (after != before) repository.putNote(OWN_HISTORY, after.encode())
            }
            val saved = ObservedStore.decode(repository.note(ObservedStore.KEY))
            val log = if (model == null) saved else saved.forModel(model.trainedThrough.toString())
            val band = if (home == AirAlertState.ACTIVE) null else model?.forReading(reading, raion, log)?.band
            val next = log.update(reading.checkedAt.toEpochMilli(), home == AirAlertState.ACTIVE, reading.activeRaions?.get("$HOME_OBLAST/$raion")?.toEpochMilli(), band)
            if (next != saved) repository.putNote(ObservedStore.KEY, ObservedStore.encode(next))
        }
    }

    private val learnLock = kotlinx.coroutines.sync.Mutex()

    /** The alerts this phone has seen at home, for the statistics that need no token. */
    const val OWN_HISTORY = "history_own"

    const val KH_MELNYTSKA_UID = "3"
    /** Rivne, Ternopil, Chernivtsi, Vinnytsia, Zhytomyr: the oblasts that border Khmelnytskyi. */
    private val NEIGHBOURS = listOf("5", "21", "26", "4", "10")

    /** Null while the state is unknown, so an unknown reading is never taken for a calm one. */
    private fun AirAlertState?.isAlert(): Boolean? = when (this) {
        null, AirAlertState.UNKNOWN -> null
        AirAlertState.ACTIVE, AirAlertState.PARTIAL -> true
        else -> false
    }
}

class SaverAlertWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val mode = AlertsRepository.Provider.get(applicationContext).preferences.snapshot().mode
        if (mode == PollMode.SAVER || mode == PollMode.PUSH) {
            val repository = AlertsRepository.Provider.get(applicationContext)
            // In Push mode the relay watches the outage schedule and Ukrenergo and pushes their changes, so this check reads them only
            // when the relay's watch is not healthy, the topic is not confirmed, or three hours passed since the last read.
            // The heartbeat is read beside the alerts, not before them: the job is shorter, and a relay that does not answer no longer
            // holds the alert reading back for its timeout.
            val health = coroutineScope {
                val heartbeat = if (mode == PollMode.PUSH) async { RelayWatch.check(applicationContext, repository) } else null
                AlertPolling.refreshAir(applicationContext, repository)
                heartbeat?.await()
            }
            if (mode == PollMode.PUSH && PushTopic.renewDue(PushTopic.subscribedAt(repository), System.currentTimeMillis())) {
                PushTopic.subscribe(repository, waitMillis = 8_000)
            }
            val lastRead = repository.note(AlertPolling.SCHEDULE_READ)?.toLongOrNull() ?: 0L
            val covered = AlertPolling.outagesCovered(health, PushTopic.subscribed(repository), lastRead, System.currentTimeMillis())
            AlertPolling.refresh(applicationContext, refreshSchedule = !covered, refreshAir = false)
            BatteryStore.sample(applicationContext, AlertsRepository.Provider.get(applicationContext), mode)
            android.util.Log.i("AlertsPoll", "Saver worker finished")
        }
        return Result.success()
    }
}

class LiveAlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var polling: Job? = null
    private var modeWatcher: Job? = null
    private val watchdog by lazy { Watchdog(AlertNotifications(this)) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(AlertNotifications.LIVE_ID, AlertNotifications(this).live(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        // A pending foreground start must promote before any mode change can stop it.
        modeWatcher?.cancel()
        modeWatcher = scope.launch {
            AlertsRepository.Provider.get(this@LiveAlertService).preferences.settings.first { it.mode != PollMode.LIVE }
            stopSelf(startId)
        }
        if (polling?.isActive != true) {
            val repository = AlertsRepository.Provider.get(this)
            polling = scope.launch {
                while (isActive) {
                    val began = android.os.SystemClock.elapsedRealtime()
                    var wait = 30_000L
                    // One failed round must never end Live in silence while its notification still says it is monitoring.
                    val live = guarded {
                        val settings = repository.preferences.snapshot()
                        if (settings.mode != PollMode.LIVE) return@guarded false
                        val wake = getSystemService(PowerManager::class.java)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ua.olex.alerts:source-request")
                        wake.acquire(10_000)
                        try {
                            AlertPolling.refreshAir(this@LiveAlertService, repository)
                        } finally {
                            if (wake.isHeld) wake.release()
                        }
                        watchdog.check(repository.alertStatus.value, repository.lastAirSuccess)
                        BatteryStore.sample(this@LiveAlertService, repository, settings.mode)
                        wait = AlertPolling.pollDelay(this@LiveAlertService, repository, settings)
                        true
                    }
                    if (live == false) break
                    delay((wait - (android.os.SystemClock.elapsedRealtime() - began)).coerceAtLeast(1L))
                }
            }
            scope.launch {
                while (isActive) {
                    guarded { AlertPolling.refresh(this@LiveAlertService, refreshSchedule = true, refreshAir = false) }
                    delay(SCHEDULE_INTERVAL.toMillis())
                }
            }
        }
        return START_STICKY
    }

    /** The block's result, or null when it failed; the failure is logged and the loop goes on. */
    private suspend fun <T> guarded(block: suspend () -> T): T? = try {
        block()
    } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        android.util.Log.e("AlertsPoll", "Live round failed; the next one follows on schedule", error)
        null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        val SCHEDULE_INTERVAL: Duration = Duration.ofHours(2)
    }
}

/** Live mode only: five minutes without a successful air check posts one notice; the next success removes it. */
internal class Watchdog(private val notifications: AlertNotifications, private val limit: Duration = Duration.ofMinutes(5)) {
    private var failingSince: Instant? = null
    private var shown = false

    fun check(status: ua.olex.alerts.data.SourceStatus, lastSuccess: Instant?, now: Instant = Instant.now()) {
        if (status == ua.olex.alerts.data.SourceStatus.AVAILABLE || status == ua.olex.alerts.data.SourceStatus.NO_TOKEN) {
            failingSince = null
            if (shown) { notifications.staleResolved(); shown = false }
            return
        }
        if (status == ua.olex.alerts.data.SourceStatus.CHECKING) return
        val since = failingSince ?: now.also { failingSince = it }
        if (!shown && Duration.between(since, now) >= limit) { notifications.stale(lastSuccess); shown = true }
    }
}
