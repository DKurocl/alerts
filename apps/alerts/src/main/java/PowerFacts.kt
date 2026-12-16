package ua.olex.alerts

import androidx.compose.runtime.Composable
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** A gap between published planned and possible outages. */
internal class PowerWindow(val from: Instant, val to: Instant) {
    val length: Duration get() = Duration.between(from, to)
}

/**
 * The longest stretch of [date] with no planned or possible outage, from [after] (now, for today) to midnight; null when the day has no planned outage
 * (then the whole day is the answer and a row would say nothing) or no stretch of at least [minimum] is left.
 */
internal fun longestWithPower(date: LocalDate, windows: List<OutageInterval>, after: Instant?, minimum: Duration = Duration.ofMinutes(30)): PowerWindow? {
    val start = date.atStartOfDay(outageZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    val listed = mergeOutages(windows).filter { it.end > start && it.start < end }.sortedBy { it.start }
    if (listed.none { it.kind == OutageKind.PLANNED }) return null
    val gaps = mutableListOf<PowerWindow>()
    var from = maxOf(start, after ?: start)
    for (outage in listed) {
        if (outage.start > from) gaps += PowerWindow(from, outage.start)
        from = maxOf(from, outage.end)
    }
    if (end > from) gaps += PowerWindow(from, end)
    return gaps.filter { it.length >= minimum }.maxByOrNull { it.length }
}

/** What to plan around, under the hero: the longest gap between listed outages, and a way to the other day's total. */
@Composable
internal fun PowerFacts(state: ScheduleState, date: LocalDate, queue: ua.olex.alerts.model.QueueId, today: Boolean, onOtherDay: () -> Unit) {
    val windows = windowsOf(state, date, queue)
    val best = longestWithPower(date, windows, if (today) state.now else null)
    val otherDate = if (today) date.plusDays(1) else date.minusDays(1)
    val other = state.rows.firstOrNull { it.date == otherDate && it.queue == queue }?.let { daySummary(otherDate, windowsOf(state, otherDate, queue)) }
    val rows = listOfNotNull<@Composable (ua.olex.family.RowPlace) -> Unit>(
        best?.let { w -> { p -> FamilyRow(p, if (today) "Longest remaining gap" else "Longest gap", "${w.from.clock()} to ${w.to.clock()} · ${w.length.hm()}\nNo planned or possible outage listed") } },
        other?.let { s -> { p -> FamilyRow(p, if (today) "Tomorrow" else "Today", if (s.off.isZero) "No outages planned" else "${s.off.hm()} planned in ${s.outages} ${if (s.outages == 1) "outage" else "outages"}", leading = { EntryIcon(Glyph.SCHEDULE) }, onClick = onOtherDay) } },
    )
    if (rows.isNotEmpty()) FamilyGroup(null, rows)
}
