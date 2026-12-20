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
internal class DayOff(val date: LocalDate, val off: Duration, val longestOff: Duration, val bestOn: Duration, val intervals: List<OutageInterval>)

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
    /** Subqueue averages and ranks use only these common dates. The owner's summary uses all saved days. */
    val comparisonDays: Int,
) {
    val totalOff: Duration = days.fold(Duration.ZERO) { sum, day -> sum + day.off }
    val averageOff: Duration get() = if (days.isEmpty()) Duration.ZERO else totalOff.dividedBy(days.size.toLong())
    /** The share of the period with power, from the days that have a saved schedule. */
    private val recordedMillis = days.sumOf {
        Duration.between(it.date.atStartOfDay(outageZone), it.date.plusDays(1).atStartOfDay(outageZone)).toMillis()
    }
    val powerShare: Double get() = if (recordedMillis == 0L) 1.0 else 1.0 - totalOff.toMillis().toDouble() / recordedMillis
    val longestOutage: DayOff? get() = days.maxByOrNull { it.longestOff }?.takeIf { !it.longestOff.isZero }
    val longestPower: DayOff? get() = days.maxByOrNull { it.bestOn }
    val worstDay: DayOff? get() = days.maxByOrNull { it.off }?.takeIf { !it.off.isZero }
    val calmestDay: DayOff? get() = days.minByOrNull { it.off }
    /** Where the owner's subqueue stands, 1 for the least time without power; null when it is not among those with data. */
    fun rank(queue: QueueId): Int? {
        val mine = queues.firstOrNull { it.queue == queue } ?: return null
        return 1 + queues.count { it.hoursPerDay < mine.hoursPerDay }
    }
}

/**
 * Statistics of [queue] over the days from [from] (null: from the first saved day) through [through], and of every subqueue over the
 * same days. A night outage that runs over midnight counts on both days it touches. Null when no day of [queue] is saved in the period.
 */
internal fun powerStats(rows: List<QueueSchedule>, queue: QueueId, from: LocalDate?, through: LocalDate): PowerStats? =
    summarizeSchedules(latestSchedules(rows), queue, from, through)

private fun latestSchedules(rows: List<QueueSchedule>) =
    rows.groupBy { it.date to it.queue }.mapValues { (_, same) -> same.maxBy { it.fetchedAt } }

// A period can start before any saved data. Use the same result in that case, but
// check all subqueues so that a different comparison group cannot be lost.
internal fun powerPeriods(rows: List<QueueSchedule>, queue: QueueId?, today: LocalDate): List<Lazy<PowerStats?>> {
    val latest = latestSchedules(rows)
    val earliest = latest.keys.minOfOrNull { it.first }
    val periods = mutableMapOf<LocalDate?, Lazy<PowerStats?>>()
    return listOf(today.minusDays(6), today.minusDays(29), null).map { start ->
        val from = start?.takeIf { earliest != null && it > earliest }
        periods.getOrPut(from) {
            lazy(LazyThreadSafetyMode.PUBLICATION) { queue?.let { summarizeSchedules(latest, it, from, today) } }
        }
    }
}

private fun summarizeSchedules(
    latest: Map<Pair<LocalDate, QueueId>, QueueSchedule>, queue: QueueId, from: LocalDate?, through: LocalDate,
): PowerStats? {
    fun planned(date: LocalDate, q: QueueId): List<OutageInterval>? {
        val row = latest[date to q] ?: return null
        val midnight = date.atStartOfDay(outageZone).toInstant()
        val carry = latest[date.minusDays(1) to q]?.intervals.orEmpty().filter { it.end > midnight }.map { it.copy(start = midnight) }
        val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
        return mergeOutages((carry + row.intervals).filter { it.kind == OutageKind.PLANNED && it.end > midnight && it.start < end })
            .map { it.copy(start = maxOf(it.start, midnight), end = minOf(it.end, end)) }
    }
    val dates = latest.keys.filter { it.second == queue && it.first <= through && (from == null || it.first >= from) }.map { it.first }.sorted()
    if (dates.isEmpty()) return null
    val affectedDays = IntArray(24)
    val recordedDays = IntArray(24)
    val days = dates.map { date ->
        val intervals = planned(date, queue).orEmpty()
        val summary = daySummary(date, intervals)
        // Count each local hour at most once per day. A short outage can miss the half-hour mark.
        val observed = BooleanArray(24)
        val affected = BooleanArray(24)
        var hour = date.atStartOfDay(outageZone)
        while (hour.toLocalDate() == date) {
            val next = hour.plusHours(1)
            val start = hour.toInstant()
            val end = next.toInstant()
            observed[hour.hour] = true
            if (intervals.any { it.start < end && it.end > start }) affected[hour.hour] = true
            hour = next
        }
        for (i in observed.indices) {
            if (observed[i]) recordedDays[i]++
            if (affected[i]) affectedDays[i]++
        }
        DayOff(date, summary.off, summary.longestOff?.let { Duration.between(it.start, it.end) } ?: Duration.ZERO, summary.best, intervals)
    }
    val hourShare = DoubleArray(24) { hour ->
        affectedDays[hour].toDouble() / recordedDays[hour].coerceAtLeast(1)
    }
    val weekdayHours = DoubleArray(7) { index ->
        days.filter { it.date.dayOfWeek.value - 1 == index }.map { it.off.toMinutes() / 60.0 }.let { if (it.isEmpty()) Double.NaN else it.average() }
    }
    // Unequal coverage can reverse the ranking. A missing publication never counts as a zero-hour day.
    val participants = QueueId.all.filter { q -> latest.keys.any { (date, id) ->
        id == q && date <= through && (from == null || date >= from)
    } }
    val shared = dates.filter { date -> participants.all { q -> (date to q) in latest } }
    val queues = if (shared.isEmpty()) emptyList() else participants.map { q ->
        val minutes = shared.sumOf { date -> daySummary(date, checkNotNull(planned(date, q))).off.toMinutes() }
        QueueHours(q, minutes.toDouble() / (60 * shared.size))
    }
    return PowerStats(days, hourShare, weekdayHours, queues, shared.size)
}
