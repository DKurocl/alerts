package ua.olex.alerts

import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import java.time.Instant

/**
 * The relay's push topic. Push mode lives on it; Live listens too, so a change reaches the phone at once and Live can check less often
 * while the relay is healthy. The note records that FCM confirmed the subscription; only that confirmation lets Live slow down.
 */
internal object PushTopic {
    private const val NOTE = "push_subscribed"

    fun wanted(mode: PollMode) = mode == PollMode.PUSH || mode == PollMode.LIVE

    /** True once FCM confirms within [waitMillis]. A late or failed answer keeps the last record: FCM retries the subscription itself. */
    suspend fun subscribe(repository: AlertsRepository, waitMillis: Long = 15_000): Boolean = try {
        // The manifest keeps FCM from starting before a mode needs it. Once one does, let FCM keep its registration fresh by itself,
        // as auto-init does; the setting persists, so a token refresh no longer waits for the app to be opened.
        FirebaseMessaging.getInstance().isAutoInitEnabled = true
        val done = withTimeoutOrNull(waitMillis) { FirebaseMessaging.getInstance().subscribeToTopic(CIVIL_TOPIC).await(); true } == true
        if (done) repository.putNote(NOTE, Instant.now().toEpochMilli().toString())
        done
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        android.util.Log.w("AlertsPoll", "push topic not subscribed: " + error.javaClass.simpleName)
        false
    }

    suspend fun unsubscribe(repository: AlertsRepository) {
        repository.putNote(NOTE, "")
        runCatching {
            FirebaseMessaging.getInstance().unsubscribeFromTopic(CIVIL_TOPIC)
            FirebaseMessaging.getInstance().isAutoInitEnabled = false
        }
    }

    /**
     * Whether the subscription should be confirmed again. Subscribing again costs one request and heals one that FCM lost (a cleared
     * Play services cache, a new token missed). The app did that only when opened; the 15-minute check now does it once a day.
     */
    internal fun renewDue(subscribedAt: Long?, now: Long): Boolean = subscribedAt == null || now - subscribedAt !in 0 until 86_400_000L

    suspend fun subscribedAt(repository: AlertsRepository): Long? = repository.note(NOTE)?.toLongOrNull()

    /** A new FCM token carries no subscriptions until the next confirmed one. */
    suspend fun forget(repository: AlertsRepository) = repository.putNote(NOTE, "")

    suspend fun subscribed(repository: AlertsRepository) = !repository.note(NOTE).isNullOrEmpty()
}
