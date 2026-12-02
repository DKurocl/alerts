package ua.olex.alerts

import androidx.compose.runtime.Composable
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** One day of one subqueue in numbers: planned hours without power, and the longest stretch with it. */
internal data class DaySummary(val off: Duration, val outages: Int, val longestOff: OutageInterval?, val bestFrom: Instant?, val bestTo: Instant?) {
    val best: Duration get() = if (bestFrom != null && bestTo != null) Duration.between(bestFrom, bestTo) else Duration.ZERO
}

internal fun daySummary(date: LocalDate, intervals: List<OutageInterval>): DaySummary {
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val planned = mergeOutages(intervals.filter { it.kind == OutageKind.PLANNED }).map { OutageInterval(maxOf(it.start, start), minOf(it.end, end), it.kind) }
        .filter { it.end > it.start }.sortedBy { it.start }
    val off = planned.fold(Duration.ZERO) { sum, i -> sum + Duration.between(i.start, i.end) }
    var from = start; var bestFrom: Instant? = null; var bestTo: Instant? = null
    fun consider(a: Instant, b: Instant) { if (b > a && (bestFrom == null || Duration.between(a, b) > Duration.between(bestFrom, bestTo))) { bestFrom = a; bestTo = b } }
    for (i in planned) { consider(from, i.start); from = i.end }
    consider(from, end)
    return DaySummary(off, planned.size, planned.maxByOrNull { Duration.between(it.start, it.end) }, bestFrom, bestTo)
}

internal fun Duration.hm(): String = "${toHours()} h" + (toMinutesPart().takeIf { it > 0 }?.let { " $it min" } ?: "")

/** How many of the twelve subqueues are off at each hour of [date], from the published schedule; null when none is published. */
internal fun loadByHour(state: ScheduleState, date: LocalDate): IntArray? {
    val days = queueDay(state, date)
    if (days.values.all { it == null }) return null
    val start = date.atStartOfDay(outageZone).toInstant()
    return IntArray(24) { hour ->
        val middle = start.plus(Duration.ofMinutes(hour * 60L + 30))
        days.values.count { windows -> windows?.any { it.kind == OutageKind.PLANNED && middle >= it.start && middle < it.end } == true }
    }
}
