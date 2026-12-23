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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import com.google.firebase.messaging.RemoteMessage
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.SourceStatus
import java.time.Instant
import java.util.concurrent.TimeUnit

internal const val CIVIL_TOPIC = "alerts-civil-khmelnytskyi-v1"

internal enum class PushRefresh { CIVIL, OUTAGE, RELAY }

internal fun refreshFromPush(topic: String?, kind: String?): PushRefresh? {
    if (topic != "/topics/$CIVIL_TOPIC") return null
    return when (kind) {
        "civil_refresh" -> PushRefresh.CIVIL
        "outage_refresh" -> PushRefresh.OUTAGE
        "relay_refresh" -> PushRefresh.RELAY
        else -> null
    }
}

class CivilPush : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // Forgetting the old confirmation is one local write. The subscription itself needs the network and can take seconds:
        // it runs as work, so it never holds the thread that delivers the next push.
        runBlocking { PushTopic.forget(AlertsRepository.Provider.get(this@CivilPush)) }
        val work = OneTimeWorkRequestBuilder<PushSubscribeWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork("push-topic-subscribe", ExistingWorkPolicy.REPLACE, work)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // Only request a fresh source read. A public post must never become a notification.
        val refresh = refreshFromPush(message.from, message.data["kind"]) ?: return
        if (refresh == PushRefresh.RELAY) {
            // The relay says one of its parts failed or recovered, or the watch on GitHub says the relay itself did: look at it now.
            val work = OneTimeWorkRequestBuilder<RelayPushWorker>()
                .setInputData(androidx.work.workDataOf("server" to message.data["server"]))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(this).enqueueUniqueWork("relay-push-check", ExistingWorkPolicy.REPLACE, work)
            return
        }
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
        // The newest push wins: it replaces an older check waiting for its retry. A read already running still finishes and is kept.
        val detected = message.data["detected"]?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val work = OneTimeWorkRequestBuilder<CivilPushWorker>()
            .setInputData(androidx.work.workDataOf("detected" to detected, "received" to System.currentTimeMillis()))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            // Even steps (10, 20, 30, 40 s) keep the early retries close together, while the feed usually catches up.
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork("civil-push-refresh", ExistingWorkPolicy.REPLACE, work)
    }
}

/**
 * A failed read has no result: retry it a few times. Never treat the status from an older poll as a successful read.
 * A read that saw no change is not retried by WorkManager: see [keepReading].
 */
internal fun retryCivilRefresh(changed: Boolean?, attempt: Int): Boolean = changed == null && attempt < 4

/**
 * A fresh hint can beat the phone's feed by tens of seconds, and in Push mode the next check after it is 15 minutes away. While the
 * relay saw the change less than three minutes ago and the feed still shows none, the same work reads again after the next of
 * [FEED_LAG_PAUSES]. It stays in the work the push started because only that one may run at once while the phone sleeps: WorkManager
 * never runs a retry as expedited work. The hint itself can never create an alert or clear one.
 */
internal fun keepReading(changed: Boolean?, detected: Long, now: Long): Boolean =
    changed == false && detected > 0 && now - detected in -5_000L..180_000L

/** 10, 15, 20, 30 and 45 s: two minutes of reading in all, closest together while the feed usually catches up. */
internal val FEED_LAG_PAUSES = listOf(10_000L, 15_000L, 20_000L, 30_000L, 45_000L)

class CivilPushWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = AlertsRepository.Provider.get(applicationContext)
        if (!PushTopic.wanted(repository.preferences.snapshot().mode)) return Result.success()
        // Only the first run compares with the push's arrival. A retry follows this work's own read, at least 10 s later.
        val received = inputData.getLong("received", 0L).takeIf { it > 0 && runAttemptCount == 0 }?.let(Instant::ofEpochMilli)
        // A newer push replaces this work and cancels it. The read itself must still finish and be kept: a cancelled read would
        // throw its answer away, and the push that replaced it would then wait for the next retry.
        var changed = withContext(NonCancellable) {
            AlertPolling.refreshAir(applicationContext, repository, force = true, after = received)
        }
        // Skipped because a read begun after this push already succeeded: that read was this push's, nothing failed.
        if (changed == null && received != null && repository.lastAirSuccess?.let { !it.isBefore(received) } == true) return Result.success()
        val detected = inputData.getLong("detected", 0L)
        for (pause in FEED_LAG_PAUSES) {
            if (!keepReading(changed, detected, System.currentTimeMillis())) break
            // A newer push cancels this wait, and its own work reads from then on.
            delay(pause)
            changed = withContext(NonCancellable) { AlertPolling.refreshAir(applicationContext, repository, force = true) }
        }
        return if (retryCivilRefresh(changed, runAttemptCount)) Result.retry() else Result.success()
    }
}

/** Subscribes to the relay's topic after FCM issued a new token. FCM's own answer can take seconds; a few retries cover a bad network. */
class PushSubscribeWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = AlertsRepository.Provider.get(applicationContext)
        if (!PushTopic.wanted(repository.preferences.snapshot().mode)) return Result.success()
        return if (PushTopic.subscribe(repository, waitMillis = 20_000) || runAttemptCount >= 4) Result.success() else Result.retry()
    }
}

/**
 * Reads the relay's health.json after a push about the relay. The push never becomes a notice by itself: "down" from the watch on GitHub counts
 * only when the relay does not answer this phone either, three times in half a minute.
 */
class RelayPushWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = AlertsRepository.Provider.get(applicationContext)
        if (!PushTopic.wanted(repository.preferences.snapshot().mode)) return Result.success()
        val server = inputData.getString("server")
        var health = repository.relayHealth()
        for (attempt in 1..2) {
            if (health.alerts || !health.problems.isNullOrEmpty()) break
            delay(15_000)
            health = repository.relayHealth()
        }
        if (server == "test") AlertNotifications(applicationContext).relayTest(health.alerts)
        RelayWatch.tell(applicationContext, repository, health, confirmed = server == "down")
        return Result.success()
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
