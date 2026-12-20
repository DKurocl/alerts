package ua.olex.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class PowerStatsTest {
    private val mine = QueueId(1, 2)
    private val other = QueueId(3, 1)
    private val today = LocalDate.of(2026, 12, 3)
    private val saved = Instant.parse("2026-12-03T06:00:00Z")
    private fun row(date: LocalDate, queue: QueueId, ranges: String) =
        QueueSchedule(date, queue, ManualSchedule.parseRanges(date, ranges, OutageKind.PLANNED), saved, false)

    @Test fun shortHistoriesReuseResultsWithoutMixingComparisonGroups() {
        val recent = row(today, mine, "08:00-12:00")
        val one = powerPeriods(listOf(recent), mine, today)
        assertTrue(one[0] === one[1] && one[1] === one[2])
        assertTrue(one.none { it.isInitialized() })
        val withOlderQueue = powerPeriods(listOf(recent, row(today.minusDays(8), other, "08:00-09:00")), mine, today)
        assertTrue(withOlderQueue[1] === withOlderQueue[2])
        assertEquals(1, withOlderQueue[0].value!!.queues.size)
        assertTrue(withOlderQueue[1].value!!.queues.isEmpty())
    }

    @Test fun periodIndexPreservesBoundariesAndMostRecentSchedule() {
        val archive = (0L..59L).map { row(today.minusDays(it), mine, "08:00-12:00") } +
            row(today, mine, "08:00-09:00").copy(fetchedAt = saved.plusSeconds(5))
        val periods = powerPeriods(archive, mine, today)
        assertEquals(listOf(7, 30, 60), periods.map { it.value!!.days.size })
        assertEquals(listOf(25L, 117L, 237L), periods.map { it.value!!.totalOff.toHours() })
        assertTrue(powerPeriods(archive, null, today).all { it.value == null })
    }

    @Test fun addsUpTheHoursAndShareOfPower() {
        val rows = listOf(row(today.minusDays(1), mine, "08:00-12:00"), row(today, mine, "08:00-12:00; 16:00-20:00"))
        val stats = powerStats(rows, mine, null, today)!!
        assertEquals(2, stats.days.size)
        assertEquals(Duration.ofHours(12), stats.totalOff)
        assertEquals(Duration.ofHours(6), stats.averageOff)
        assertEquals(1.0 - 12.0 / 48.0, stats.powerShare, 1e-9)
        assertEquals(Duration.ofHours(4), stats.longestOutage!!.longestOff)
        assertEquals(today, stats.worstDay!!.date)
        assertEquals(today.minusDays(1), stats.calmestDay!!.date)
    }

    @Test fun anOutageOverMidnightCountsOnBothDays() {
        val start = today.minusDays(1).atStartOfDay(ua.olex.alerts.model.outageZone).toInstant().plus(Duration.ofHours(22))
        val night = listOf(ua.olex.alerts.model.OutageInterval(start, start.plus(Duration.ofHours(4)), OutageKind.PLANNED))
        val rows = listOf(QueueSchedule(today.minusDays(1), mine, night, saved, false), row(today, mine, "no outages"))
        val stats = powerStats(rows, mine, null, today)!!
        assertEquals(Duration.ofHours(2), stats.days.first { it.date == today }.off)
        assertEquals("22:00-24:00", stats.days.first().intervals.single().label(today.minusDays(1)))
        assertEquals("00:00-02:00", stats.days.last().intervals.single().label(today))
        assertEquals(Duration.ofHours(2), stats.days.first { it.date == today.minusDays(1) }.off)
    }

    @Test fun theListAndChartBothUseTheNewestSchedule() {
        val old = row(today, mine, "08:00-12:00")
        val replacement = row(today, mine, "14:00-15:00").copy(fetchedAt = saved.plusSeconds(60))
        val stats = powerStats(listOf(old, replacement), mine, null, today)!!
        assertEquals("14:00-15:00", stats.days.single().intervals.single().label(today))
        assertEquals(Duration.ofHours(1), stats.totalOff)
        assertEquals(0.0, stats.hourShare[8], 1e-9)
    }

    @Test fun theWindowCutsOffOlderDaysAndAnEmptyOneGivesNothing() {
        val rows = listOf(row(today.minusDays(10), mine, "08:00-12:00"), row(today, mine, "08:00-10:00"))
        assertEquals(1, powerStats(rows, mine, today.minusDays(6), today)!!.days.size)
        assertNull(powerStats(rows, mine, today.plusDays(1), today.plusDays(2)))
        assertNull(powerStats(rows, other, null, today))
    }

    @Test fun briefOutagesCountOncePerHourAndEqualSubqueuesShareRank() {
        val times = "08:00-08:10; 08:45-09:00"
        val stats = powerStats(listOf(row(today, mine, times), row(today, other, times)), mine, null, today)!!
        assertEquals(1.0, stats.hourShare[8], 1e-9)
        assertEquals(0.0, stats.hourShare[9], 1e-9)
        assertEquals(1, stats.rank(mine))
        assertEquals(1, stats.rank(other))
    }

    @Test fun scheduledShareUsesTheLengthOfTheLocalDay() {
        val spring = LocalDate.of(2024, 3, 31)
        val stats = powerStats(listOf(row(spring, mine, "12:00-13:00")), mine, null, spring)!!
        assertEquals(22.0 / 23.0, stats.powerShare, 1e-9)
        assertEquals(1.0, stats.hourShare[12], 1e-9)
    }

    @Test fun subqueueRankingUsesOnlySharedDatesEvenWhenAveragesWouldReverse() {
        val rows = listOf(row(today, mine, "08:00-09:00"), row(today, other, "08:00-10:00"),
            row(today.minusDays(1), mine, "00:00-15:00"))
        val stats = powerStats(rows, mine, null, today)!!
        assertEquals(2, stats.days.size)
        assertEquals(1, stats.comparisonDays)
        assertEquals(Duration.ofHours(16), stats.totalOff)
        assertEquals(1, stats.rank(mine))
        assertEquals(2, stats.rank(other))
        assertEquals(1.0, stats.queues.first { it.queue == mine }.hoursPerDay, 0.0)
    }

    @Test fun disjointDaysCannotBeRanked() {
        val rows = listOf(row(today, mine, "08:00-09:00"), row(today.minusDays(1), other, "08:00-10:00"))
        val stats = powerStats(rows, mine, null, today)!!
        assertEquals(0, stats.comparisonDays)
        assertNull(stats.rank(mine))
        assertTrue(stats.queues.isEmpty())
        assertEquals(Duration.ofHours(1), stats.totalOff)
    }

    @Test fun ranksTheSubqueuesAndFindsTheHourOffMostOften() {
        val rows = listOf(row(today, mine, "08:00-12:00"), row(today, other, "08:00-10:00"), row(today.minusDays(1), mine, "09:00-11:00"))
        val stats = powerStats(rows, mine, null, today)!!
        assertEquals(2, stats.queues.size)
        assertEquals(2, stats.rank(mine))
        assertEquals(1, stats.rank(other))
        assertEquals(1.0, stats.hourShare[9], 1e-9)
        assertEquals(0.5, stats.hourShare[11], 1e-9)
        assertTrue(stats.weekdayHours[today.dayOfWeek.value - 1] > 0)
    }
}
