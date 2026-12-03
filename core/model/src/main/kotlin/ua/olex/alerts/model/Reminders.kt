package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant

enum class ReminderKind(val lead: Duration) {
    CHARGE(Duration.ofHours(2)),
    THIRTY_MINUTES(Duration.ofMinutes(30)),
    TEN_MINUTES(Duration.ofMinutes(10)),
}

data class OutageReminder(val outageStart: Instant, val kind: ReminderKind, val at: Instant)

object ReminderPlanner {
    fun plan(now: Instant, intervals: Iterable<OutageInterval>): List<OutageReminder> {
        val planned = mergeOutages(intervals.filter { it.kind == OutageKind.PLANNED })
        val active = planned.filter { now in it }
        val result = mutableListOf<OutageReminder>()
        for (interval in planned) {
            if (interval.start <= now) continue
            for (kind in ReminderKind.entries) {
                val deadline = interval.start.minus(kind.lead)
                if (deadline >= now && active.none { deadline in it }) {
                    result += OutageReminder(interval.start, kind, deadline)
                }
            }
        }
        return result.sortedBy { it.at }
    }

    /**
     * When the next planned outage ends, for a "power should be back" notice; null when none does. An end at midnight is skipped: the schedule
     * of the next day may simply not be published yet, and "back" would then be a guess.
     */
    fun nextReturn(now: Instant, intervals: Iterable<OutageInterval>): Instant? =
        mergeOutages(intervals.filter { it.kind == OutageKind.PLANNED }).map { it.end }
            .filter { it > now && it.atZone(outageZone).toLocalTime() != java.time.LocalTime.MIDNIGHT }.minOrNull()

    fun shouldCharge(now: Instant, outageStart: Instant, batteryPercent: Int, threshold: Int): Boolean {
        require(batteryPercent in 0..100 && threshold in 0..100)
        return batteryPercent < threshold && now < outageStart &&
            Duration.between(now, outageStart) <= ReminderKind.CHARGE.lead
    }
}
