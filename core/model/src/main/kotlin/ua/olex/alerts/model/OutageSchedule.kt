package ua.olex.alerts.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

val outageZone: ZoneId = ZoneId.of("Europe/Kyiv")

data class QueueId(val group: Int, val subgroup: Int) {
    init {
        require(group in 1..6 && subgroup in 1..2) { "Invalid outage subqueue" }
    }

    override fun toString(): String = "$group.$subgroup"

    companion object {
        val all: List<QueueId> = (1..6).flatMap { group -> (1..2).map { QueueId(group, it) } }

        fun parse(value: String): QueueId? = all.firstOrNull { it.toString() == value.trim() }
    }
}

enum class OutageKind { PLANNED, POSSIBLE }

data class OutageInterval(val start: Instant, val end: Instant, val kind: OutageKind) {
    init {
        require(start < end) { "Outage end must follow its start" }
    }

    operator fun contains(time: Instant): Boolean = time >= start && time < end
}

/** A published day. A subqueue in [unreadable] had a row the parser could not read: its hours are unknown, not "no outages". */
data class ScheduleDay(val date: LocalDate, val queues: Map<QueueId, List<OutageInterval>>, val unreadable: Set<QueueId> = emptySet())

enum class ScheduledPower { UNKNOWN, NO_SCHEDULED_OUTAGE, POSSIBLE_OUTAGE, PLANNED_OUTAGE }

fun scheduledPowerAt(days: List<ScheduleDay>, queue: QueueId, time: Instant): ScheduledPower {
    val date = time.atZone(outageZone).toLocalDate()
    val today = days.singleOrNull { it.date == date }?.queues?.get(queue)
    val yesterday = days.singleOrNull { it.date == date.minusDays(1) }?.queues?.get(queue)
    val intervals = yesterday.orEmpty() + today.orEmpty()
    return when {
        intervals.any { it.kind == OutageKind.PLANNED && time in it } -> ScheduledPower.PLANNED_OUTAGE
        intervals.any { it.kind == OutageKind.POSSIBLE && time in it } -> ScheduledPower.POSSIBLE_OUTAGE
        today == null -> ScheduledPower.UNKNOWN
        else -> ScheduledPower.NO_SCHEDULED_OUTAGE
    }
}

fun mergeOutages(intervals: Iterable<OutageInterval>): List<OutageInterval> =
    intervals.groupBy { it.kind }.values.flatMap { sameKind ->
        val merged = mutableListOf<OutageInterval>()
        for (interval in sameKind.sortedBy { it.start }) {
            val previous = merged.lastOrNull()
            if (previous != null && interval.start <= previous.end) {
                merged[merged.lastIndex] = previous.copy(end = maxOf(previous.end, interval.end))
            } else {
                merged += interval
            }
        }
        merged
    }.sortedWith(compareBy(OutageInterval::start, OutageInterval::kind))

enum class ScheduleChange { PUBLISHED, CHANGED }

/** What a new copy of one day's schedule means for the owner: newly published, changed, or nothing worth a notice. */
fun scheduleChange(before: List<OutageInterval>?, after: List<OutageInterval>?): ScheduleChange? = when {
    after == null -> null
    before == null -> ScheduleChange.PUBLISHED
    mergeOutages(before).sortedBy { it.start } != mergeOutages(after).sortedBy { it.start } -> ScheduleChange.CHANGED
    else -> null
}
