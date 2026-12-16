package ua.olex.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.outageZone
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class PowerFactsTest {
    private val date = LocalDate.of(2026, 12, 3)
    private fun at(time: String): Instant = date.atTime(LocalTime.parse(time)).atZone(outageZone).toInstant()
    private fun planned(ranges: String) = ManualSchedule.parseRanges(date, ranges, OutageKind.PLANNED)

    @Test fun findsTheLongestStretchWithPower() {
        val best = longestWithPower(date, planned("02:00-04:00; 08:00-12:00; 20:00-22:00"), null)!!
        assertEquals(at("12:00"), best.from)
        assertEquals(at("20:00"), best.to)
    }

    @Test fun possibleOutagesSplitAGapWithoutBeingCountedAsPlanned() {
        val all = planned("12:00-14:00; 19:00-22:00") +
            ManualSchedule.parseRanges(date, "17:00-18:00", OutageKind.POSSIBLE)
        val best = longestWithPower(date, all, at("11:00"))!!
        assertEquals(at("14:00"), best.from)
        assertEquals(at("17:00"), best.to)
        assertEquals(5L, daySummary(date, all).off.toHours())
        assertEquals("Possible outage", powerStatus(date, all, at("17:30"), true).headline)
        assertEquals("Scheduled outage", powerStatus(date, all, at("19:00"), true).headline)
        assertEquals("Outage schedule. Planned 12:00 to 14:00, 19:00 to 22:00. Possible 17:00 to 18:00.", scheduleDescription(date, all))
    }

    @Test fun expiredPossibleWindowDoesNotSuggestAnotherOutage() {
        val windows = ManualSchedule.parseRanges(date, "08:00-12:00", OutageKind.POSSIBLE)
        assertNull(highlightedOutage(windows, at("12:00")))
        assertEquals("No more outages listed today", powerStatus(date, windows, at("12:00"), true).headline)
    }

    @Test fun powerChartAlignsLocalTimeAcrossBothClockChanges() {
        val spring = LocalDate.of(2024, 3, 31)
        val autumn = LocalDate.of(2024, 10, 27)
        assertEquals(23, hoursInDay(spring))
        assertEquals(25, hoursInDay(autumn))
        assertEquals(11 / 23f, timeAxisFraction(spring, 12))
        assertEquals(13 / 25f, timeAxisFraction(autumn, 12))
        for (day in listOf(spring, autumn, date)) {
            assertEquals(0f, timeAxisFraction(day, 0))
            assertEquals(1f, timeAxisFraction(day, 24))
        }
    }

    @Test fun countsFromNowForToday() {
        val best = longestWithPower(date, planned("08:00-12:00; 14:00-15:00"), at("12:30"))!!
        assertEquals(at("15:00"), best.from)
        assertEquals(date.plusDays(1).atStartOfDay(outageZone).toInstant(), best.to)
    }

    @Test fun saysNothingWhenThereIsNoOutageOrNoStretchLeft() {
        assertNull(longestWithPower(date, emptyList(), null))
        assertNull(longestWithPower(date, ManualSchedule.parseRanges(date, "10:00-12:00", OutageKind.POSSIBLE), null))
        assertNull(longestWithPower(date, planned("08:00-24:00"), at("12:00")))
    }
}
