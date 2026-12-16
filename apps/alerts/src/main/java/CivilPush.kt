package ua.olex.alerts

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessagingService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.google.firebase.messaging.RemoteMessage
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.SourceStatus
import java.time.Instant
import java.util.concurrent.TimeUnit

internal const val CIVIL_TOPIC = "alerts-civil-khmelnytskyi-v1"

internal enum class PushRefresh { CIVIL, OUTAGE }

internal fun refreshFromPush(topic: String?, kind: String?): PushRefresh? {
    if (topic != "/topics/$CIVIL_TOPIC") return null
    return when (kind) {
        "civil_refresh" -> PushRefresh.CIVIL
        "outage_refresh" -> PushRefresh.OUTAGE
        else -> null
    }
}

class CivilPush : FirebaseMessagingService() {
    override fun onNewToken(token: String) = runBlocking {
        val repository = AlertsRepository.Provider.get(this@CivilPush)
        PushTopic.forget(repository)
        if (PushTopic.wanted(repository.preferences.settings.first().mode)) PushTopic.subscribe(repository, waitMillis = 20_000)
        Unit
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // Only request a fresh source read. A public post must never become a notification.
        val refresh = refreshFromPush(message.from, message.data["kind"]) ?: return
        if (refresh == PushRefresh.OUTAGE) {
            // The relay saw the outage schedule or Ukrenergo's findings change: read them now, not at the next periodic check.
            val work = OneTimeWorkRequestBuilder<OutagePushWorker>()
                .setInputData(androidx.work.Data.Builder().putString("what", message.data["what"].orEmpty()).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(this).enqueueUniqueWork("outage-push-refresh", ExistingWorkPolicy.REPLACE, work)
            return
        }
        // The newest push wins: each one reads the sources afresh, so an older check still running has nothing left to add.
        val detected = message.data["detected"]?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val work = OneTimeWorkRequestBuilder<CivilPushWorker>()
            .setInputData(androidx.work.workDataOf("detected" to detected))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork("civil-push-refresh", ExistingWorkPolicy.REPLACE, work)
    }
}

/**
 * A failed or coalesced request has no result. Never treat the status from an older poll as a successful read.
 * A fresh hint can beat the phone's feed by tens of seconds. Allow two retries in that case, then leave it to
 * the existing fallback. The hint itself can never create an alert or clear one.
 */
internal fun retryCivilRefresh(changed: Boolean?, attempt: Int, detected: Long, now: Long): Boolean = when (changed) {
    null -> attempt < 4
    true -> false
    false -> attempt < 2 && detected > 0 && now - detected in -5_000L..120_000L
}

class CivilPushWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = AlertsRepository.Provider.get(applicationContext)
        if (!PushTopic.wanted(repository.preferences.snapshot().mode)) return Result.success()
        val changed = AlertPolling.refreshAir(applicationContext, repository, force = true)
        val detected = inputData.getLong("detected", 0L)
        return if (retryCivilRefresh(changed, runAttemptCount, detected, System.currentTimeMillis())) Result.retry() else Result.success()
    }
}

class OutagePushWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = AlertsRepository.Provider.get(applicationContext)
        if (!PushTopic.wanted(repository.preferences.snapshot().mode)) return Result.success()
        AlertPolling.refresh(applicationContext, refreshSchedule = true, refreshAir = false, forceGrid = "grid" in inputData.getString("what").orEmpty())
        // Two more tries, 30 s and a minute later, when the schedule page did not answer.
        val read = repository.scheduleStatus.value == SourceStatus.AVAILABLE
        return if (read || runAttemptCount >= 2) Result.success() else Result.retry()
    }
}
