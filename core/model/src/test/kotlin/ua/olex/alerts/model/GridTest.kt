package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class GridTest {
    private val now = Instant.parse("2026-12-02T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 2)
    private fun event(kind: GridKind, hoursAgo: Long, regions: Set<String> = emptySet(), date: LocalDate? = null, from: Double? = null, to: Double? = null) =
        GridEvent("x$kind$hoursAgo", now.minusSeconds(hoursAgo * 3600), kind, regions, from, to, date, "h")
    private fun level(vararg events: GridEvent) = GridAssessment.assess(events.toList(), now, today, "3") { "oblast $it" }

    @Test fun emergencyOutagesNamedForTheOblastWin() {
        assertEquals(GridLevel.EMERGENCY_HERE, level(event(GridKind.SCHEDULES, 2, date = today, from = 1.0, to = 3.5), event(GridKind.EMERGENCY, 3, setOf("3"))).level)
        // Not named, or too old: it does not count as ours.
        assertEquals(GridLevel.SCHEDULES, level(event(GridKind.SCHEDULES, 2, date = today, from = 1.0, to = 3.5), event(GridKind.EMERGENCY, 3, setOf("14"))).level)
        assertEquals(GridLevel.WATCH, level(event(GridKind.EMERGENCY, 9, setOf("3"))).level) // past the window: a watch, not the alarm
    }

    @Test fun schedulesCountForTodayAndLaterButNotForYesterday() {
        val s = level(event(GridKind.SCHEDULES, 1, date = today.plusDays(1), from = 0.5, to = 3.5))
        assertEquals("Check your subqueue for times. Up to 3.5 queues may be off at once.", s.detail)
        assertEquals(GridLevel.CALM, level(event(GridKind.SCHEDULES, -1, date = today)).level)
        assertEquals(GridLevel.SCHEDULES, s.level); assertEquals(3.5, s.queuesTo!!, 0.0)
        assertEquals(GridLevel.CALM, level(event(GridKind.SCHEDULES, 20, date = today.minusDays(1), from = 1.0, to = 3.5)).level)
    }

    @Test fun anAttackElsewhereIsAWatchNotAnAlarmAndFadesAfterAHalfDay() {
        val watch = level(event(GridKind.ATTACK, 4, setOf("14", "22")))
        assertEquals(GridLevel.WATCH, watch.level)
        assertEquals(true, "oblast 14" in watch.detail)
        assertEquals(GridLevel.CALM, level(event(GridKind.ATTACK, 30, setOf("14"))).level)
    }
}
