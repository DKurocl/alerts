package ua.olex.alerts.sources

import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.alerts.model.GridKind
import java.time.Instant
import java.time.LocalDate

/** The day an outage schedule applies to, read from Ukrenergo's words, across the turn of the year. */
class GridDatesTest {
    private fun scheduleDate(text: String, postedAt: String): LocalDate? =
        GridParser.parse(listOf(TgPost("1", Instant.parse(postedAt), text))).first { it.kind == GridKind.SCHEDULES }.date

    private val body = "\nГрафіки погодинних відключень діятимуть від 1 до 3 черг."

    @Test fun aDateJustBeforeNewYearIsLastYearsWhenPostedInJanuary() {
        assertEquals(LocalDate.of(2026, 12, 31), scheduleDate("31 грудня" + body, "2026-12-31T22:30:00Z")) // 00:30 on 1 January in Kyiv
    }

    @Test fun aJanuaryDateIsNextYearsWhenPostedOnNewYearsEve() {
        assertEquals(LocalDate.of(2027, 1, 1), scheduleDate("Завтра, 1 січня" + body, "2026-12-31T15:00:00Z"))
    }

    @Test fun aDateInTheSameMonthStaysInTheSameYear() {
        assertEquals(LocalDate.of(2026, 12, 23), scheduleDate("23 грудня" + body, "2026-12-22T15:00:00Z"))
        assertEquals(LocalDate.of(2026, 12, 23), scheduleDate("Завтра" + body, "2026-12-22T15:00:00Z"))
    }
}
