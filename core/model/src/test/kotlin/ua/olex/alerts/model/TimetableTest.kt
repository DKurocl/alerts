package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class TimetableTest {
    private val timetable = Timetable.builtIn

    private fun at(text: String) = LocalDateTime.parse(text).atZone(outageZone).toInstant()

    @Test fun weeksAlternateFromTheNumeratorAnchor() {
        assertEquals(WeekKind.NUMERATOR, timetable.week(LocalDate.of(2026, 9, 16)))
        assertEquals(WeekKind.DENOMINATOR, timetable.week(LocalDate.of(2026, 12, 1)))
        assertEquals(WeekKind.NUMERATOR, timetable.week(LocalDate.of(2026, 12, 1), shift = true))
    }

    @Test fun tuesdayDenominatorHasTheTwoCyberLabs() {
        val day = timetable.slots(LocalDate.of(2026, 12, 1))
        assertEquals(listOf(5, 6), day.map { it.lesson.pair })
        assertEquals(at("2026-12-01T14:35"), day.first().start)
    }

    @Test fun fridaysRepeatTheWeekdaysInTurn() {
        assertEquals(1, timetable.fridayRepeats(LocalDate.of(2026, 9, 4)))
        assertEquals(2, timetable.fridayRepeats(LocalDate.of(2026, 12, 4)))
        assertEquals(null, Timetable(timetable.data.copy(fridayCycle = emptyList())).fridayRepeats(LocalDate.of(2026, 12, 4)))
        assertEquals(3, timetable.fridayRepeats(LocalDate.of(2026, 12, 4), fridayOffset = 1))
        assertTrue(timetable.slots(LocalDate.of(2026, 12, 5)).isEmpty())
    }

    @Test fun upcomingIsTheCurrentClassThenTheNextOneAndNothingAfterTheTerm() {
        assertEquals(5, timetable.upcoming(at("2026-12-01T15:00"))?.lesson?.pair)
        assertEquals(6, timetable.upcoming(at("2026-12-01T16:00"))?.lesson?.pair)
        assertEquals(LocalDate.of(2026, 12, 2), timetable.upcoming(at("2026-12-01T18:00"))?.date)
        assertNull(timetable.upcoming(at("2026-12-21T08:00")))
    }
}
