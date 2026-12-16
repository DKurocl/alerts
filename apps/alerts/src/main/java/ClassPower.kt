package ua.olex.alerts

import ua.olex.alerts.model.ClassSlot
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.outageZone

/**
 * What a planned outage does to one class: nothing (null), the whole class, or the hours of it. A possible outage is not mentioned,
 * because a note on every class that "may" lose power would be read as noise.
 */
internal fun ClassSlot.powerNote(windows: List<OutageInterval>): String? {
    val hits = windows.filter { it.kind == OutageKind.PLANNED && it.start < end && it.end > start }.sortedBy { it.start }
    if (hits.isEmpty()) return null
    if (hits.any { it.start <= start && it.end >= end }) return "Planned outage throughout class"
    return "Planned outage " + hits.joinToString(", ") {
        timeFormat.format(maxOf(it.start, start).atZone(outageZone)) + " to " + timeFormat.format(minOf(it.end, end).atZone(outageZone))
    }
}

/** The note for [slot] from the saved schedules of [queue]; null without a queue or without a schedule for that day. */
internal fun powerNoteFor(state: ScheduleState, queue: QueueId?, slot: ClassSlot): String? =
    if (queue == null) null else slot.powerNote(windowsOf(state, slot.date, queue))?.let { "Subqueue $queue · $it" }

/** The classes an alert from [from] to [to] overlapped, in order; a date outside the term has none. */
internal fun classesDuring(timetable: ua.olex.alerts.model.Timetable, shift: Boolean, offset: Int, from: java.time.Instant, to: java.time.Instant): List<ClassSlot> {
    if (to <= from) return emptyList()
    var date = from.atZone(outageZone).toLocalDate()
    val last = to.atZone(outageZone).toLocalDate()
    val found = mutableListOf<ClassSlot>()
    while (date <= last) {
        found += timetable.slots(date, shift, offset).filter { it.start < to && it.end > from }
        date = date.plusDays(1)
    }
    return found
}
