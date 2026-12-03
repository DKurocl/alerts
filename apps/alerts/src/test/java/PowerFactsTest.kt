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
