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

@Composable
internal fun PowerNumbers(state: ScheduleState, queue: QueueId, date: LocalDate) {
    val today = daySummary(date, queueDay(state, date)[queue].orEmpty())
    val load = loadByHour(state, date)
    val others = (1..7).map { date.minusDays(it.toLong()) }.mapNotNull { d ->
        state.past.firstOrNull { it.date == d && it.queue == queue }?.let { daySummary(d, it.intervals) }
    }
    val yesterday = state.past.firstOrNull { it.date == date.minusDays(1) && it.queue == queue }?.let { daySummary(it.date, it.intervals) }
    FamilyGroup("The day in numbers", buildList<@Composable (ua.olex.family.RowPlace) -> Unit> {
        add { p -> FamilyRow(p, if (today.outages == 0) "No planned outages" else "Without power ${today.off.hm()}",
            if (today.outages == 0) "Nothing planned for subqueue $queue" else "${today.outages} outage" + (if (today.outages > 1) "s" else "") + today.longestOff?.let { ", longest ${Duration.between(it.start, it.end).hm()} (${it.label(date)})" }.orEmpty(),
            leading = { EntryIcon(Glyph.BOLT) }) }
        if (today.bestFrom != null && today.outages > 0) add { p ->
            val from = today.bestFrom.atZone(outageZone).format(timeFormat); val to = today.bestTo!!.atZone(outageZone).let { if (it.toLocalDate() > date) "24:00" else it.format(timeFormat) }
            FamilyRow(p, "Longest time with power ${today.best.hm()}", "$from to $to. A good window to charge things and run the washing machine.", leading = { EntryIcon(Glyph.BATTERY_CHARGING_FULL) })
        }
        if (yesterday != null || others.isNotEmpty()) add { p ->
            val average = if (others.isEmpty()) null else Duration.ofMinutes(others.map { it.off.toMinutes() }.average().toLong())
            FamilyRow(p, "Compared with other days", listOfNotNull(yesterday?.let { "Yesterday ${it.off.hm()}" }, average?.let { "average of the last ${others.size} days ${it.hm()}" }).joinToString(", "),
                leading = { EntryIcon(Glyph.HISTORY) })
        }
        if (load != null) add { p ->
            val peak = load.indices.maxByOrNull { load[it] } ?: 0
            FamilyRow(p, "Busiest hour ${"%02d".format(peak)}:00", "${load[peak]} of 12 subqueues are off at once. The lightest hours have ${load.min()}.", leading = { EntryIcon(Glyph.SPEED) })
        }
    })
}
