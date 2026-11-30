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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.model.AirAlertState
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

internal object AlertPolling {
    private const val SAVER_NAME = "alerts-saver"

    fun applyMode(context: Context, mode: PollMode) {
        val live = Intent(context, LiveAlertService::class.java)
        val work = WorkManager.getInstance(context)
        if (mode == PollMode.LIVE) context.startForegroundService(live) else context.stopService(live)
        if (mode == PollMode.SAVER) {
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
        if (refreshSchedule) {
            repository.refreshSchedule()
            OutageAlarms(context).reschedule()
            AlertSurfaces.refresh(context)
        }
        if (refreshAir) refreshAir(context, repository)
    }

    suspend fun refreshAir(context: Context, repository: AlertsRepository) {
        val (previous, current) = repository.refreshAir() ?: return
        val value = current.states[KH_MELNYTSKA_UID] ?: AirAlertState.UNKNOWN
        val prefs = repository.preferences.snapshot()
        val prior = previous?.takeIf { it.isFresh(current.checkedAt, prefs.mode) }?.states?.get(KH_MELNYTSKA_UID)
        AlertNotifications(context).air(prior, value, prefs.alarmStream)
        if (prefs.neighbours) {
            val earlier = previous?.takeIf { it.isFresh(current.checkedAt, prefs.mode) }?.states
            val started = NEIGHBOURS.filter { uid -> earlier != null && earlier[uid].isAlert() == false && current.states[uid].isAlert() == true }
            if (started.isNotEmpty() && value.isAlert() != true) AlertNotifications(context).neighbours(started)
        }
        if (prior != value) AlertSurfaces.refresh(context)
    }

    const val KH_MELNYTSKA_UID = "3"
    /** Rivne, Ternopil, Chernivtsi, Vinnytsia, Zhytomyr: the oblasts that border Khmelnytska. */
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
        if (AlertsRepository.Provider.get(applicationContext).preferences.snapshot().mode == PollMode.SAVER) {
            AlertPolling.refresh(applicationContext, refreshSchedule = true)
        }
        return Result.success()
    }
}

class LiveAlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var polling: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(AlertNotifications.LIVE_ID, AlertNotifications(this).live(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (polling?.isActive != true) {
            val repository = AlertsRepository.Provider.get(this)
            polling = scope.launch {
                while (isActive) {
                    val settings = repository.preferences.snapshot()
                    if (settings.mode != PollMode.LIVE) break
                    val began = android.os.SystemClock.elapsedRealtime()
                    if (settings.hasToken) {
                        val wake = getSystemService(PowerManager::class.java)
                            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ua.olex.alerts:source-request")
                        wake.acquire(10_000)
                        try {
                            AlertPolling.refreshAir(this@LiveAlertService, repository)
                        } finally {
                            if (wake.isHeld) wake.release()
                        }
                    }
                    delay((30_000 - (android.os.SystemClock.elapsedRealtime() - began)).coerceAtLeast(1L))
                }
                stopSelf()
            }
            scope.launch {
                var checkedAt: Instant? = null
                while (isActive) {
                    val now = Instant.now()
                    if (checkedAt?.let { Duration.between(it, now) < SCHEDULE_INTERVAL } != true) {
                        AlertPolling.refresh(this@LiveAlertService, refreshSchedule = true, refreshAir = false)
                        checkedAt = now
                    }
                    delay(60_000)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        val SCHEDULE_INTERVAL: Duration = Duration.ofHours(2)
    }
}
