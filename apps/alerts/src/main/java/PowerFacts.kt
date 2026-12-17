package ua.olex.alerts

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.EntryIcon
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

/** Keep the usable gap with the time ranges. It is supporting copy, not an action. */
@Composable
internal fun PowerGap(date: LocalDate, intervals: List<OutageInterval>, now: Instant?) {
    val gap = longestWithPower(date, intervals, now) ?: return
    val end = if (gap.to == date.plusDays(1).atStartOfDay(outageZone).toInstant()) "24:00" else gap.to.clock()
    val label = if (now == null) "Longest gap in the outage plan" else "Longest gap left in the outage plan"
    Text("$label · ${gap.from.clock()} to $end (${gap.length.hm()})",
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun otherDayRow(
    state: ScheduleState, date: LocalDate, queue: ua.olex.alerts.model.QueueId, today: Boolean, onOtherDay: () -> Unit,
): (@Composable (ua.olex.family.RowPlace) -> Unit)? {
    val otherDate = if (today) date.plusDays(1) else date.minusDays(1)
    val other = state.rows.firstOrNull { it.date == otherDate && it.queue == queue }?.let { daySummary(otherDate, windowsOf(state, otherDate, queue)) }
    return other?.let { s -> { place ->
        val summary = if (s.off.isZero) "No outages planned"
            else "${s.off.hm()} planned in ${s.outages} ${if (s.outages == 1) "outage" else "outages"}"
        FamilyRow(place, if (today) "Tomorrow" else "Today", summary,
            leading = { EntryIcon(Glyph.SCHEDULE) }, onClick = onOtherDay)
    } }
}
