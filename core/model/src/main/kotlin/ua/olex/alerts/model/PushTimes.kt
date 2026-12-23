package ua.olex.alerts.model

/** How far network time is ahead of the phone's clock, and the most it can be wrong by; both in ms. */
data class ClockCheck(val ahead: Long, val error: Long)

/**
 * One push on its way from the relay to a notice, in epoch ms. [detected] and [sent] are by the relay's clock, [accepted] is FCM's, [received]
 * is the phone's. [stages] count from [received] by the phone's steady clock, so a change of its time does not touch them.
 */
data class PushTrace(
    val received: Long,
    val test: Boolean,
    val number: Int? = null,
    val detected: Long? = null,
    val sent: Long? = null,
    val accepted: Long? = null,
    val screenOn: Boolean = false,
    /** Android's deep sleep (Doze). */
    val asleep: Boolean = false,
    /** FCM delivered it at a lower priority than the relay asked for. */
    val lowered: Boolean = false,
    val stages: Map<String, Long> = emptyMap(),
    val clock: ClockCheck? = null,
) {
    /** From the relay's send to the moment the system took the notice. Null without a notice or a known clock. */
    val toNotice: Long? get() {
        val from = sent ?: return null
        val shown = stages[SHOWN] ?: return null
        return received + (clock ?: return null).ahead + shown - from
    }

    companion object {
        const val WORK = "work"
        const val READ = "read"
        const val SHOWN = "shown"
        const val AGAIN = "again"
        const val CLOCK = "clock"
        const val END = "end"
        const val STOPPED = "stopped"
    }
}

enum class PushMoment { SCREEN_ON, SCREEN_OFF, ASLEEP }

data class PushSpan(val pushes: Int, val typical: Long, val slowest: Long)

/**
 * What the phone's push log says. The log is lines of words: "R id key=value..." when a push arrives, "S id stage ms key=value..." as its work
 * goes on, "T ms on" and "T ms off" around a speed test. The id is the time of arrival. Lines of one push can come in any order.
 */
data class PushReport(val traces: List<PushTrace> = emptyList(), val testsArrived: Int = 0, val testsMissed: Int = 0) {
    fun spans(): Map<PushMoment, PushSpan> = traces.groupBy {
        if (it.asleep) PushMoment.ASLEEP else if (it.screenOn) PushMoment.SCREEN_ON else PushMoment.SCREEN_OFF
    }.mapNotNull { (moment, pushes) ->
        val times = pushes.mapNotNull { it.toNotice }.sorted()
        if (times.isEmpty()) null else moment to PushSpan(times.size, times[(times.size - 1) / 2], times.last())
    }.toMap()

    companion object {
        /** A clock check stands for pushes this close to it: a phone's clock drifts by far less than a second in that time. */
        private const val CLOCK_HOLDS = 6 * 3_600_000L

        fun of(log: String): PushReport {
            val heads = LinkedHashMap<Long, Map<String, String>>()
            val stages = HashMap<Long, MutableMap<String, Long>>()
            val clocks = sortedMapOf<Long, ClockCheck>()
            var testBegan = 0L
            for (line in log.lineSequence()) {
                val words = line.trim().split(' ')
                val id = words.getOrNull(1)?.toLongOrNull() ?: continue
                val values = words.drop(2).filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
                when (words[0]) {
                    "R" -> heads[id] = values
                    "T" -> if (words.getOrNull(2) == "on") testBegan = id
                    "S" -> {
                        val name = words.getOrNull(2) ?: continue
                        val at = words.getOrNull(3)?.toLongOrNull() ?: continue
                        // The first of a kind is the one that counts: later reads and retries repeat the names.
                        stages.getOrPut(id, ::LinkedHashMap).putIfAbsent(name, at)
                        val ahead = values["ahead"]?.toLongOrNull()
                        val error = values["error"]?.toLongOrNull()
                        if (name == PushTrace.CLOCK && ahead != null && error != null) clocks[id] = ClockCheck(ahead, error)
                    }
                }
            }
            val traces = heads.map { (id, v) ->
                fun time(key: String) = v[key]?.toLongOrNull()?.takeIf { it > 0 }
                val clock = clocks[id] ?: clocks.entries.minByOrNull { kotlin.math.abs(it.key - id) }?.takeIf { kotlin.math.abs(it.key - id) <= CLOCK_HOLDS }?.value
                PushTrace(id, v["kind"] == "test", v["n"]?.toIntOrNull(), time("detected"), time("sent"), time("accepted"),
                    v["screen"] == "1", v["asleep"] == "1", v["asked"] == "1" && v["priority"] != "1", stages[id].orEmpty(), clock)
            }.sortedBy { it.received }
            val tests = traces.filter { it.test && it.received >= testBegan && it.number != null }.distinctBy { it.number to it.sent }.sortedBy { it.sent ?: it.received }
            // A number lower than the one before means the relay began to count again, and says nothing of lost ones.
            val missed = tests.zipWithNext { a, b -> (b.number!! - a.number!! - 1).coerceAtLeast(0) }.sum()
            return PushReport(traces, tests.size, missed)
        }
    }
}
