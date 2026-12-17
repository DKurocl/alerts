package ua.olex.alerts

import ua.olex.alerts.model.ClassSlot
import ua.olex.alerts.model.Timetable
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The classes of a term as an iCalendar file, so they can sit in any calendar app: one event per class, times in UTC, text escaped and folded as RFC 5545 asks. */
internal object ClassCalendar {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun build(timetable: Timetable, shift: Boolean, fridayOffset: Int, name: String = "Classes"): String {
        val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Alerts//Classes//EN", "CALSCALE:GREGORIAN", "X-WR-CALNAME:${escape(name)}")
        var date = timetable.termStart
        while (date <= timetable.termEnd) {
            timetable.slots(date, shift, fridayOffset).forEach { lines += event(it) }
            date = date.plusDays(1)
        }
        lines += "END:VCALENDAR"
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    private fun event(slot: ClassSlot): List<String> {
        val lesson = slot.lesson
        val place = if (lesson.room.isEmpty()) "" else "room ${lesson.room}"
        val details = listOf(lesson.kind.label, place, lesson.displayTeacher).filter { it.isNotBlank() }.joinToString(", ")
        return listOf(
            "BEGIN:VEVENT",
            "UID:${slot.date}-${lesson.pair}-${(lesson.subject + lesson.weeks).hashCode().toUInt()}@alerts.olex",
            "DTSTAMP:${stamp.format(slot.start)}",
            "DTSTART:${stamp.format(slot.start)}",
            "DTEND:${stamp.format(slot.end)}",
            "SUMMARY:${escape(lesson.displaySubject)}",
            "LOCATION:${escape(lesson.room)}",
            "DESCRIPTION:${escape(details)}",
            "END:VEVENT",
        )
    }

    internal fun escape(text: String) = text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n")

    /** Lines longer than 75 bytes continue on the next line after a space; a character is never split in the middle. */
    internal fun fold(line: String): String {
        val out = StringBuilder()
        var bytes = 0
        for (char in line.codePoints().toArray().map { String(Character.toChars(it)) }) {
            val size = char.toByteArray().size
            if (bytes + size > 75) { out.append("\r\n "); bytes = 1 }
            out.append(char); bytes += size
        }
        return out.toString()
    }
}
