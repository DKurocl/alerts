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
import java.util.concurrent.TimeUnit

internal const val CIVIL_TOPIC = "alerts-civil-khmelnytskyi-v1"

class CivilPush : FirebaseMessagingService() {
    override fun onNewToken(token: String) = runBlocking {
        val repository = AlertsRepository.Provider.get(this@CivilPush)
        PushTopic.forget(repository)
        if (PushTopic.wanted(repository.preferences.settings.first().mode)) PushTopic.subscribe(repository, waitMillis = 20_000)
        Unit
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.from != "/topics/$CIVIL_TOPIC") return
        // A target the relay sees near home: told at once, no refresh needed.
        if (message.data["kind"] == "target_near") { AlertNotifications(this).targetNear(message.data); return }
        if (message.data["kind"] == "outage_refresh") {
            // The relay saw the outage schedule or Ukrenergo's findings change: read them now, not at the next periodic check.
            val work = OneTimeWorkRequestBuilder<OutagePushWorker>()
                .setInputData(androidx.work.Data.Builder().putString("what", message.data["what"].orEmpty()).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(this).enqueueUniqueWork("outage-push-refresh", ExistingWorkPolicy.REPLACE, work)
            return
        }
        if (message.data["kind"] != "civil_refresh") return
        // The newest push wins: each one reads the sources afresh, so an older check still running has nothing left to add.
        val work = OneTimeWorkRequestBuilder<CivilPushWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork("civil-push-refresh", ExistingWorkPolicy.REPLACE, work)
    }
}

class CivilPushWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = AlertsRepository.Provider.get(applicationContext)
        if (!PushTopic.wanted(repository.preferences.snapshot().mode)) return Result.success()
        AlertPolling.refreshAir(applicationContext, repository, force = true)
        // The push said the alert changed; a source that did not answer just now must not swallow that. Four more tries, 15 s to 2 min apart,
        // then the 15-minute check takes over.
        val answered = repository.alertStatus.value == SourceStatus.AVAILABLE || repository.alertStatus.value == SourceStatus.NO_TOKEN
        return if (answered || runAttemptCount >= 4) Result.success() else Result.retry()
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
