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
    if (hits.any { it.start <= start && it.end >= end }) return "No power for the whole class"
    return "No power " + hits.joinToString(", ") {
        timeFormat.format(maxOf(it.start, start).atZone(outageZone)) + " to " + timeFormat.format(minOf(it.end, end).atZone(outageZone))
    }
}

/** The note for [slot] from the saved schedules of [queue]; null without a queue or without a schedule for that day. */
internal fun powerNoteFor(state: ScheduleState, queue: QueueId?, slot: ClassSlot): String? =
    if (queue == null) null else slot.powerNote(windowsOf(state, slot.date, queue))
