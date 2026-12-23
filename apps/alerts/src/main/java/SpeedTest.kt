package ua.olex.alerts

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.model.PushTrace
import java.time.Duration
import java.time.Instant

/**
 * Numbered test pushes the relay sends on a topic of its own (relay/civil_push.py, send_test), about 22 a day and never during an alert.
 * This phone listens only while its owner runs the test, for three days at most. Each one goes the way of a real push, a read of the alert
 * feed included, and ends in a silent notice that says it is a test.
 */
internal object SpeedTest {
    const val TOPIC = "alerts-speed-test-v1"
    private val LENGTH: Duration = Duration.ofDays(3)

    private fun store(context: Context): SharedPreferences = context.getSharedPreferences("speed-test", Context.MODE_PRIVATE)

    fun until(context: Context): Long = store(context).getLong("until", 0L)

    fun running(context: Context, now: Long = System.currentTimeMillis()): Boolean = now < until(context)

    /** False when FCM did not confirm the topic: the test then does not begin. */
    suspend fun start(context: Context): Boolean {
        if (!subscribe()) return false
        val now = System.currentTimeMillis()
        store(context).edit { putLong("until", now + LENGTH.toMillis()) }
        PushLog.append(context, "T $now on")
        return true
    }

    fun stop(context: Context) {
        store(context).edit { putLong("until", 0L) }
        PushLog.append(context, "T ${System.currentTimeMillis()} off")
        // FCM keeps trying by itself. Until it succeeds a test that still comes is left alone.
        FirebaseMessaging.getInstance().unsubscribeFromTopic(TOPIC)
    }

    suspend fun subscribe(): Boolean = try {
        withTimeoutOrNull(15_000) { FirebaseMessaging.getInstance().subscribeToTopic(TOPIC).await(); true } == true
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        android.util.Log.w("AlertsPoll", "speed test topic not subscribed: " + error.javaClass.simpleName)
        false
    }

    fun received(context: Context, message: RemoteMessage, arrival: PushArrival) {
        if (message.data["kind"] != "speed_test" || until(context) == 0L) return
        if (!running(context, arrival.wall)) return stop(context)
        enqueue(context, arrival, follow = message.data["follow"] == "1")
        PushLog.received(context, message, arrival, test = true)
    }

    fun enqueue(context: Context, arrival: PushArrival, follow: Boolean) {
        // The same kind of work as a real push's, but never in its place: that one has a name of its own.
        val work = OneTimeWorkRequestBuilder<SpeedTestWorker>()
            .setInputData(workDataOf(*PushLog.input(arrival), "follow" to follow))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueue(work)
    }
}

/** What [CivilPushWorker] does for a real push, with a test's notice at the end. The read is a real one: an alert it finds is told as always. */
class SpeedTestWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trace = PushLog.of(this)
        return trace.followed {
            val repository = AlertsRepository.Provider.get(applicationContext)
            val received = Instant.ofEpochMilli(inputData.getLong("trace", 0L))
            // Null is a read that failed, or one not needed because another has just succeeded.
            trace.stage(PushTrace.READ, "changed" to AlertPolling.refreshAir(applicationContext, repository, force = true, after = received))
            AlertNotifications(applicationContext).speedTest()
            trace.notice(test = true, expected = true)
            trace.clock()
            // The reads that follow a real push while the feed is behind, at the same pauses.
            if (inputData.getBoolean("follow", false)) for (pause in FEED_LAG_PAUSES) {
                delay(pause)
                trace.stage(PushTrace.AGAIN, "changed" to AlertPolling.refreshAir(applicationContext, repository, force = true))
            }
            Result.success()
        }
    }
}
