package ua.olex.alerts

import android.content.Context
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.RelayHealth
import java.time.Duration
import java.time.Instant

/**
 * Push mode rests on the relay: when it stops, no push says an alert began, and only the 15-minute check is left. Each check reads the
 * relay's heartbeat; ten minutes without one (two checks in a row) posts one notice, and the first healthy answer removes it.
 */
internal object RelayWatch {
    private const val KEY = "relay_down_since"
    private val LIMIT: Duration = Duration.ofMinutes(10)

    /** Leaving Push mode: the relay no longer matters, so neither does its notice. */
    suspend fun reset(context: Context, repository: AlertsRepository) {
        repository.putNote(KEY, "")
        AlertNotifications(context).relayBack()
    }

    /** Reads the heartbeat, updates the notice and returns what it read. */
    suspend fun check(context: Context, repository: AlertsRepository, now: Instant = Instant.now()): RelayHealth {
        val notices = AlertNotifications(context)
        val health = repository.relayHealth(now)
        if (health.alerts) {
            if (!repository.note(KEY).isNullOrEmpty()) repository.putNote(KEY, "")
            notices.relayBack()
            return health
        }
        val since = repository.note(KEY)?.toLongOrNull()?.let(Instant::ofEpochMilli)
            ?: now.also { repository.putNote(KEY, it.toEpochMilli().toString()) }
        if (Duration.between(since, now) >= LIMIT) notices.relayDown(since)
        return health
    }
}
