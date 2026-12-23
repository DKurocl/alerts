package ua.olex.alerts

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.RelayHealth
import ua.olex.alerts.data.RelayProblem
import java.time.Duration
import java.time.Instant

/**
 * Push mode rests on the relay: when it stops, no push says an alert began, and only the 15-minute check is left. That check (and Live's
 * own look every ten minutes while it is calm) reads the relay's heartbeat, and a push about the relay asks for the same read at once.
 *
 * Each outage is told once, and once more, silently, when it is over. The relay judges its own parts and Telegram and says them in
 * health.json after ten minutes. That it does not answer at all this phone judges: ten minutes without a heartbeat (two checks in a
 * row), or one failed look when the watch on GitHub has already found it down for five (scripts/watch_relay.py).
 */
internal object RelayWatch {
    const val SERVER = "server"
    const val ALERTS = "alerts"
    const val MAP = "map"
    const val TELEGRAM = "telegram"
    val NAMES = listOf(SERVER, ALERTS, MAP, TELEGRAM)

    private const val DOWN = "relay_down_since"
    private const val TOLD = "relay_told"
    private val lock = Mutex()

    /** Leaving the modes that use the relay: it no longer matters, so neither do its notices. */
    suspend fun reset(context: Context, repository: AlertsRepository) {
        save(repository, load(repository), RelayMemory())
        AlertNotifications(context).relayClear()
    }

    /** Reads the heartbeat, updates the notices and returns what it read. */
    suspend fun check(context: Context, repository: AlertsRepository, now: Instant = Instant.now()): RelayHealth =
        repository.relayHealth(now).also { tell(context, repository, it, confirmed = false, now) }

    /** [confirmed]: something else has already seen the relay down, so one failed look of this phone is enough. */
    suspend fun tell(context: Context, repository: AlertsRepository, health: RelayHealth, confirmed: Boolean, now: Instant = Instant.now()) {
        // A periodic check and a push can look at the same moment: one of them tells.
        lock.withLock {
            val memory = load(repository)
            val step = memory.next(health, confirmed, now)
            save(repository, memory, step.memory)
            step.post(AlertNotifications(context), now)
        }
    }

    private suspend fun load(repository: AlertsRepository) = RelayMemory.decode(repository.note(DOWN), repository.note(TOLD))

    private suspend fun save(repository: AlertsRepository, before: RelayMemory, after: RelayMemory) {
        if (after.downSince != before.downSince) repository.putNote(DOWN, after.downSince?.toEpochMilli()?.toString().orEmpty())
        if (after.told != before.told) repository.putNote(TOLD, after.encodeTold())
    }
}

/** What the phone knows of the relay between two looks: since when it has not answered, and the problems already told with their start. */
internal data class RelayMemory(val downSince: Instant? = null, val told: Map<String, Instant> = emptyMap()) {
    fun encodeTold(): String = told.entries.joinToString(";") { it.key + "=" + it.value.toEpochMilli() }

    fun next(health: RelayHealth, confirmed: Boolean, now: Instant): RelayStep {
        val problems = health.problems.orEmpty().filterKeys { it in RelayWatch.NAMES && it != RelayWatch.SERVER }
        if (!health.alerts && RelayWatch.ALERTS !in problems) {
            // No answer says nothing about the other problems: they stay as they were.
            val since = downSince ?: now
            val tell = RelayWatch.SERVER !in told && (confirmed || Duration.between(since, now) >= LIMIT)
            val begun = if (tell) mapOf(RelayWatch.SERVER to RelayProblem(since)) else emptyMap()
            return RelayStep(RelayMemory(since, told + begun.mapValues { it.value.since }), begun, emptyMap())
        }
        val begun = problems - told.keys
        // The relay answers, so it is back; of its own problems only a list that says so can end one.
        val ended = told.filterKeys { it == RelayWatch.SERVER || (health.problems != null && it !in problems) }
        return RelayStep(RelayMemory(null, told - ended.keys + begun.mapValues { it.value.since }), begun, ended)
    }

    companion object {
        private val LIMIT: Duration = Duration.ofMinutes(10)

        fun decode(down: String?, told: String?) = RelayMemory(
            down?.toLongOrNull()?.let(Instant::ofEpochMilli),
            told.orEmpty().split(';').mapNotNull { entry ->
                entry.substringAfter('=', "").toLongOrNull()?.let { entry.substringBefore('=') to Instant.ofEpochMilli(it) }
            }.filter { it.first in RelayWatch.NAMES }.toMap(),
        )
    }
}

/** What one look changed: the memory to keep, the problems to tell and those that are over. */
internal data class RelayStep(val memory: RelayMemory, val begun: Map<String, RelayProblem>, val ended: Map<String, Instant>) {
    fun post(notices: AlertNotifications, now: Instant) {
        ended.forEach { (name, since) -> notices.relayRecovered(name, since, now) }
        begun.forEach { (name, problem) -> notices.relayProblem(name, problem) }
    }
}
