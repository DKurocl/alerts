package ua.olex.alerts.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OutageScheduleTest {
    private val date = LocalDate.of(2026, 11, 30)
    private val queue = QueueId(6, 1)

    @Test fun acceptsOvernightAndEndOfDayRanges() {
        val ranges = ManualSchedule.parseRanges(date, "06:00-07:00; 23:00-24:00", OutageKind.PLANNED)
        assertEquals(at("00:00", 1), ranges.last().end)
        val overnight = ManualSchedule.parseRanges(date, "23:00-01:00", OutageKind.PLANNED)
        val day = ScheduleDay(date, mapOf(queue to overnight))
        assertEquals(ScheduledPower.PLANNED_OUTAGE, scheduledPowerAt(listOf(day), queue, at("00:30", 1)))
        assertEquals(ScheduledPower.UNKNOWN, scheduledPowerAt(listOf(day), queue, at("01:00", 1)))
        assertEquals(ScheduledPower.UNKNOWN, scheduledPowerAt(listOf(day), QueueId(1, 1), at("23:30")))
    }

    @Test fun distinguishesPossibleIntervalsAndMergesAdditions() {
        val ranges = ManualSchedule.parsePost(date, queue, """
            30.11.2026
            Додаткові години відсутності:
            Підчерга 6.1 \u2013 13:00-14:00
            Години відсутності:
            Підчерга 6.1 - 14:00-17:00
            Можливі відключення:
            Підчерга 6.1 - 20:00-22:00
        """.trimIndent().replace("\\u2013", "\u2013"))
        assertEquals(
            listOf(
                OutageInterval(at("13:00"), at("17:00"), OutageKind.PLANNED),
                OutageInterval(at("20:00"), at("22:00"), OutageKind.POSSIBLE),
            ),
            ranges,
        )
        val day = listOf(ScheduleDay(date, mapOf(queue to ranges)))
        assertEquals(ScheduledPower.POSSIBLE_OUTAGE, scheduledPowerAt(day, queue, at("20:30")))
        assertEquals(ScheduledPower.NO_SCHEDULED_OUTAGE, scheduledPowerAt(day, queue, at("22:00")))
    }

    @Test fun rejectsMalformedAndWrongDayManualInput() {
        listOf("24:00-01:00", "12:60-14:00", "12:00-12:00", "12:00-14:00; later", "").forEach {
            assertThrows(ScheduleFormatException::class.java) { ManualSchedule.parsePost(date, queue, it) }
        }
        assertThrows(ScheduleFormatException::class.java) {
            ManualSchedule.parsePost(date, queue, "29.11.2026\nПідчерга 6.1 - 12:00-14:00")
        }
        assertEquals(emptyList<OutageInterval>(), ManualSchedule.parsePost(date, queue, "No outages"))
    }

    @Test fun plansOnlyUpcomingConfirmedOutagesAndChecksBatteryAtDelivery() {
        val planned = ManualSchedule.parseRanges(date, "14:00-16:00", OutageKind.PLANNED)
        val possible = ManualSchedule.parseRanges(date, "16:00-17:00", OutageKind.POSSIBLE)
        val reminders = ReminderPlanner.plan(at("12:00"), planned + possible)
        assertEquals(listOf(at("12:00"), at("13:30"), at("13:50")), reminders.map(OutageReminder::at))
        assertTrue(ReminderPlanner.shouldCharge(at("12:03"), at("14:00"), 40, 50))
        assertFalse(ReminderPlanner.shouldCharge(at("12:03"), at("14:00"), 50, 50))
        assertFalse(ReminderPlanner.shouldCharge(at("14:00"), at("14:00"), 40, 50))
        assertEquals(1, ReminderPlanner.plan(at("13:45"), planned + possible).size)
    }

    @Test fun findsWhenTheNextPlannedOutageEnds() {
        val planned = ManualSchedule.parseRanges(date, "14:00-16:00; 18:00-19:00", OutageKind.PLANNED)
        val possible = ManualSchedule.parseRanges(date, "10:00-11:00", OutageKind.POSSIBLE)
        assertEquals(at("16:00"), ReminderPlanner.nextReturn(at("12:00"), planned + possible))
        assertEquals(at("16:00"), ReminderPlanner.nextReturn(at("15:00"), planned))
        assertEquals(at("19:00"), ReminderPlanner.nextReturn(at("16:00"), planned))
        assertEquals(null, ReminderPlanner.nextReturn(at("19:00"), planned))
        assertEquals(null, ReminderPlanner.nextReturn(at("12:00"), possible))
    }

    @Test fun doesNotAnnounceAReturnAtMidnightWhenTheNextDayIsUnknown() {
        val late = ManualSchedule.parseRanges(date, "22:00-24:00", OutageKind.PLANNED)
        assertEquals(null, ReminderPlanner.nextReturn(at("23:00"), late))
    }

    private fun at(time: String, days: Long = 0): Instant =
        date.plusDays(days).atTime(LocalTime.parse(time)).atZone(outageZone).toInstant()
}
