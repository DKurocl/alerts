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
import kotlinx.coroutines.cancel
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
        val mode = AlertsRepository.Provider.get(context).preferences.snapshot().mode
        // Subscribing again costs nothing and heals a subscription lost with a new FCM token or a cleared Play services cache.
        if (mode == PollMode.PUSH) runCatching { com.google.firebase.messaging.FirebaseMessaging.getInstance().subscribeToTopic(CIVIL_TOPIC) }
        try {
            applyMode(context, mode)
        } catch (error: android.app.ForegroundServiceStartNotAllowedException) {
            android.util.Log.w("AlertsPoll", "Android deferred monitoring until the app is visible", error)
        }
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

    suspend fun refresh(context: Context, refreshSchedule: Boolean, refreshAir: Boolean = true) {
        val repository = AlertsRepository.Provider.get(context)
        if (refreshAir) refreshAir(context, repository)
        if (refreshSchedule) {
            val today = java.time.LocalDate.now(outageZone)
            val queue = repository.preferences.snapshot().queue
            val before = repository.scheduleNow(today)
            if (repository.refreshSchedule(today) && queue != null && before.isNotEmpty()) {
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
            repository.refreshGrid()?.let { fresh -> gridNotices(context, repository, fresh) }
            AlertSurfaces.refresh(context)
        }
    }

    /** [force]: a push from the relay says the alert changed, so check now even if the last check was moments ago. */
    suspend fun refreshAir(context: Context, repository: AlertsRepository, force: Boolean = false) {
        val (previous, current) = repository.refreshAir(force) ?: return
        val prefs = repository.preferences.snapshot()
        val value = current.home(prefs.raion, prefs.nearbyFull)
        val recentBaseline = previous?.isFresh(current.checkedAt, prefs.mode) == true
        val prior = previous?.home(prefs.raion, prefs.nearbyFull)
        val where = if (prior == AirAlertState.ACTIVE && value != AirAlertState.ACTIVE) "${prefs.raion.raionShort()} raion"
            else if (current.states[HOME_OBLAST] == AirAlertState.ACTIVE || current.raionActive("$HOME_OBLAST/${prefs.raion}") == null) "Khmelnytskyi oblast"
            else if (current.raionActive("$HOME_OBLAST/${prefs.raion}") == false) current.homeRaions().joinToString(", ") { it.raionShort() } + " raion"
            else "${prefs.raion.raionShort()} raion"
        AlertNotifications(context).air(prior, value, prefs.alarmStream, where, current.homeRaions().filter { it != prefs.raion },
            recentBaseline = recentBaseline, monitoring = prefs.mode != PollMode.OFF)
        if (prefs.neighbours) {
            val earlier = previous?.takeIf { it.isFresh(current.checkedAt, prefs.mode) }?.states
            val started = NEIGHBOURS.filter { uid -> earlier != null && earlier[uid].isAlert() == false && current.states[uid].isAlert() == true }
            if (started.isNotEmpty() && value.isAlert() != true) AlertNotifications(context).neighbours(started)
        }
        if (!recentBaseline || prior != value) AlertSurfaces.refresh(context)
        if (previous?.copy(checkedAt = current.checkedAt) != current) CivilMapWidget.update(context)
        learn(context, repository, current, prefs.raion, value)
    }

    /** Ukrenergo announced hourly schedules, or reports emergency outages or cuts in the owner's oblast: one notice per finding. */
    private suspend fun gridNotices(context: Context, repository: AlertsRepository, fresh: List<ua.olex.alerts.model.GridEvent>) {
        val today = java.time.LocalDate.now(outageZone)
        val notices = AlertNotifications(context)
        for (e in fresh.sortedBy { it.at }) {
            if (java.time.Duration.between(e.at, Instant.now()) > java.time.Duration.ofHours(6)) continue
            val date = e.date
            when {
                e.kind == ua.olex.alerts.model.GridKind.SCHEDULES && date != null && date >= today -> notices.grid("grid_schedules", 860,
                    if (date == today) "Hourly outage schedules today" else "Hourly outage schedules tomorrow",
                    "Ukrenergo: " + (e.queuesTo?.let { "up to ${if (it == it.toLong().toDouble()) it.toLong() else it} queues off at a time. " }.orEmpty()) + "Check your subqueue in Alerts.")
                e.kind == ua.olex.alerts.model.GridKind.EMERGENCY && KH_MELNYTSKA_UID in e.regions -> notices.grid("grid_emergency", 861, "Emergency outages in your oblast", "Hourly schedules do not apply until the grid recovers.")
                e.kind == ua.olex.alerts.model.GridKind.OUTAGES && KH_MELNYTSKA_UID in e.regions -> notices.grid("grid_emergency", 862, "Ukrenergo reports power cuts in your oblast", "Caused by attacks. Repairs follow when security allows.")
            }
        }
    }

    /**
     * How long Live waits before the next check: 30 seconds, or 45 while nothing is happening near (no alert at home or in the neighbouring
     * oblasts, and the outlook model sees a quiet hour). Fewer radio wakeups for most of the day, and any sign of activity brings back 30.
     */
    suspend fun pollDelay(context: Context, repository: AlertsRepository, settings: ua.olex.alerts.data.AlertSettings): Long {
        if (!settings.smartPolling) return 30_000
        val air = repository.currentAir.first() ?: return 30_000
        if (air.home(settings.raion, settings.nearbyFull) != AirAlertState.NO_ALERT_REPORTED) return 30_000
        val quiet = (NEIGHBOURS + ua.olex.alerts.model.OutlookModel.RING2).none { air.states[it].isAlert() != false }
        val low = OutlookStore.get(context)?.forReading(air, settings.raion)?.band == ua.olex.alerts.model.RiskBand.LOW
        return if (quiet && low) 45_000 else 30_000
    }

    /** Keeps the phone's own record of alerts and how the forecasts turned out; every poll feeds it, so it learns without a server. */
    private suspend fun learn(context: Context, repository: AlertsRepository, reading: ua.olex.alerts.data.AirSnapshot, raion: String, home: AirAlertState) {
        val band = if (home == AirAlertState.ACTIVE) null else OutlookStore.get(context)?.forReading(reading, raion)?.band
        // A read, a change and a write: polls from the service, the worker and the screen must not interleave, or one overwrites the other.
        learnLock.withLock {
            if (home != AirAlertState.UNKNOWN) {
                val before = ua.olex.alerts.model.OwnHistory.decode(repository.note(OWN_HISTORY))
                val after = before.update(reading.checkedAt.toEpochMilli(), home == AirAlertState.ACTIVE, reading.activeRaions?.get("$HOME_OBLAST/$raion")?.toEpochMilli())
                if (after != before) repository.putNote(OWN_HISTORY, after.encode())
            }
            val log = ObservedStore.decode(repository.note(ObservedStore.KEY))
            val next = log.update(reading.checkedAt.toEpochMilli(), home == AirAlertState.ACTIVE, reading.activeRaions?.get("$HOME_OBLAST/$raion")?.toEpochMilli(), band)
            if (next != log) repository.putNote(ObservedStore.KEY, ObservedStore.encode(next))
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
            AlertPolling.refresh(applicationContext, refreshSchedule = true)
            if (mode == PollMode.PUSH) RelayWatch.check(applicationContext, AlertsRepository.Provider.get(applicationContext))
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
