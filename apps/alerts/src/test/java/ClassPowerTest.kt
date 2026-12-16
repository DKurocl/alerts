package ua.olex.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.olex.alerts.model.ClassKind
import ua.olex.alerts.model.ClassSlot
import ua.olex.alerts.model.Lesson
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.WeekKind
import ua.olex.alerts.model.outageZone
import java.time.Instant
import java.time.LocalDate

class ClassPowerTest {
    private val date = LocalDate.of(2026, 12, 3)
    private fun at(time: String): Instant = date.atTime(java.time.LocalTime.parse(time)).atZone(outageZone).toInstant()
    private val lesson = Lesson(4, 3, WeekKind.EVERY, ClassKind.LECTURE, "Networks", "1-210", "T")
    private val slot = ClassSlot(date, lesson, at("11:10"), at("12:30"))
    private fun windows(ranges: String, kind: OutageKind = OutageKind.PLANNED) = ManualSchedule.parseRanges(date, ranges, kind)

    @Test fun saysNothingWhenThePowerStaysOn() {
        assertNull(slot.powerNote(windows("08:00-10:00")))
        assertNull(slot.powerNote(windows("12:30-14:00")))
        assertNull(slot.powerNote(emptyList()))
    }

    @Test fun namesTheHoursOverlappingThePlan() {
        assertEquals("Planned outage 11:10 to 12:00", slot.powerNote(windows("10:00-12:00")))
        assertEquals("Planned outage 11:30 to 12:30", slot.powerNote(windows("11:30-14:00")))
        assertEquals("Planned outage 11:30 to 11:45", slot.powerNote(windows("11:30-11:45")))
    }

    @Test fun saysWholeClassWhenTheOutageCoversIt() {
        assertEquals("Planned outage throughout class", slot.powerNote(windows("10:00-13:00")))
    }

    @Test fun ignoresPossibleOutages() {
        assertNull(slot.powerNote(windows("11:00-13:00", OutageKind.POSSIBLE)))
    }
}

class ClassesDuringTest {
    private val tuesday = LocalDate.of(2026, 12, 1)
    private fun at(time: String): Instant = tuesday.atTime(java.time.LocalTime.parse(time)).atZone(outageZone).toInstant()
    private val timetable = ua.olex.alerts.model.Timetable.builtIn
    private val first = timetable.slots(tuesday, false, 0)

    @Test fun findsTheClassesAnAlertOverlapped() {
        val slot = first.first()
        val hits = classesDuring(timetable, false, 0, slot.start.minusSeconds(600), slot.start.plusSeconds(60))
        assertEquals(listOf(slot), hits)
    }

    @Test fun anAlertBetweenClassesOverlapsNone() {
        val gap = first.zipWithNext().firstOrNull { (a, b) -> b.start > a.end }
        if (gap != null) assertEquals(emptyList<ClassSlot>(), classesDuring(timetable, false, 0, gap.first.end, gap.second.start))
        assertEquals(emptyList<ClassSlot>(), classesDuring(timetable, false, 0, at("02:00"), at("04:00")))
    }

    @Test fun anEmptyOrReversedAlertOverlapsNone() {
        assertEquals(emptyList<ClassSlot>(), classesDuring(timetable, false, 0, at("10:00"), at("10:00")))
    }
}
