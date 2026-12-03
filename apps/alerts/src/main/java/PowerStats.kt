package ua.olex.alerts

import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import java.time.Duration
import java.time.LocalDate

/** One day of the owner's subqueue: planned time without power, the longest single outage and the longest stretch with power. */
internal class DayOff(val date: LocalDate, val off: Duration, val longestOff: Duration, val bestOn: Duration)

/** One subqueue's average planned time without power per day over the same period. */
internal class QueueHours(val queue: QueueId, val hoursPerDay: Double)

/**
 * The saved schedules of a period in numbers. Planned outages as the operator published them, not a measurement of the real power.
 * [hourShare] is, for each hour of the day, the share of days the subqueue was off at that hour; [weekdayHours] the average hours off per
 * weekday (Monday first, NaN when that weekday has no data).
 */
internal class PowerStats(
    val days: List<DayOff>,
    val hourShare: DoubleArray,
    val weekdayHours: DoubleArray,
    val queues: List<QueueHours>,
) {
    val totalOff: Duration = days.fold(Duration.ZERO) { sum, day -> sum + day.off }
    val averageOff: Duration get() = if (days.isEmpty()) Duration.ZERO else totalOff.dividedBy(days.size.toLong())
    /** The share of the period with power, from the days that have a saved schedule. */
    val powerShare: Double get() = if (days.isEmpty()) 1.0 else 1.0 - totalOff.toMillis().toDouble() / (days.size * Duration.ofDays(1).toMillis())
    val longestOutage: DayOff? get() = days.maxByOrNull { it.longestOff }?.takeIf { !it.longestOff.isZero }
    val longestPower: DayOff? get() = days.maxByOrNull { it.bestOn }
    val worstDay: DayOff? get() = days.maxByOrNull { it.off }?.takeIf { !it.off.isZero }
    val calmestDay: DayOff? get() = days.minByOrNull { it.off }
    /** Where the owner's subqueue stands, 1 for the least time without power; null when it is not among those with data. */
    fun rank(queue: QueueId): Int? = queues.sortedBy { it.hoursPerDay }.indexOfFirst { it.queue == queue }.takeIf { it >= 0 }?.plus(1)
}

/**
 * Statistics of [queue] over the days from [from] (null: from the first saved day) through [through], and of every subqueue over the
 * same days. A night outage that runs over midnight counts on both days it touches. Null when no day of [queue] is saved in the period.
 */
internal fun powerStats(rows: List<QueueSchedule>, queue: QueueId, from: LocalDate?, through: LocalDate): PowerStats? {
    val latest = rows.groupBy { it.date to it.queue }.mapValues { (_, same) -> same.maxBy { it.fetchedAt } }
    fun planned(date: LocalDate, q: QueueId): List<OutageInterval>? {
        val row = latest[date to q] ?: return null
        val midnight = date.atStartOfDay(outageZone).toInstant()
        val carry = latest[date.minusDays(1) to q]?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
        return mergeOutages((carry + row.intervals).filter { it.kind == OutageKind.PLANNED })
    }
    val dates = latest.keys.filter { it.second == queue && it.first <= through && (from == null || it.first >= from) }.map { it.first }.sorted()
    if (dates.isEmpty()) return null
    val days = dates.map { date ->
        val summary = daySummary(date, planned(date, queue).orEmpty())
        DayOff(date, summary.off, summary.longestOff?.let { Duration.between(it.start, it.end) } ?: Duration.ZERO, summary.best)
    }
    val hourShare = DoubleArray(24) { hour ->
        dates.count { date ->
            val middle = date.atStartOfDay(outageZone).toInstant().plus(Duration.ofMinutes(hour * 60L + 30))
            planned(date, queue).orEmpty().any { middle >= it.start && middle < it.end }
        }.toDouble() / dates.size
    }
    val weekdayHours = DoubleArray(7) { index ->
        days.filter { it.date.dayOfWeek.value - 1 == index }.map { it.off.toMinutes() / 60.0 }.let { if (it.isEmpty()) Double.NaN else it.average() }
    }
    val queues = QueueId.all.mapNotNull { q ->
        val hours = latest.keys.filter { it.second == q && it.first <= through && (from == null || it.first >= from) }
            .map { daySummary(it.first, planned(it.first, q).orEmpty()).off.toMinutes() / 60.0 }
        if (hours.isEmpty()) null else QueueHours(q, hours.average())
    }
    return PowerStats(days, hourShare, weekdayHours, queues)
}
