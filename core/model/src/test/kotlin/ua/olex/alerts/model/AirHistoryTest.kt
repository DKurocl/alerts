package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class AirHistoryTest {
    @Test
    fun mergesOverlappingReportsAndClipsToTheSnapshotWindow() {
        val time = Instant.parse("2026-11-30T09:00:00Z")
        val cutoff = time.minus(Duration.ofDays(30))
        val records = listOf(
            AirAlertPeriod("1", "3", "3", time.minusSeconds(3600), time.minusSeconds(1800), null),
            AirAlertPeriod("2", "3", "73", time.minusSeconds(2700), null, null),
            AirAlertPeriod("3", "3", "3", cutoff.minusSeconds(600), cutoff.plusSeconds(600), null),
            AirAlertPeriod("4", "4", "4", cutoff, time, null),
            AirAlertPeriod("5", null, "77", cutoff, time, null),
            AirAlertPeriod("6", "3", "3", time.plusSeconds(1), null, null),
        )
        val windows = reportedAirWindows(records, "3", time)
        assertEquals(listOf(Duration.ofMinutes(10), Duration.ofHours(1)), windows.map { it.duration })
        assertEquals(cutoff, windows.first().start)
        assertEquals(time, windows.last().end)
    }

    @Test
    fun doesNotCountZeroDurationOrExpiredEntries() {
        val time = Instant.parse("2026-11-30T09:00:00Z")
        val expired = time.minus(Duration.ofDays(31))
        val records = listOf(
            AirAlertPeriod("1", "3", "3", time, time, null),
            AirAlertPeriod("2", "3", "3", expired.minusSeconds(60), expired, null),
        )
        assertEquals(emptyList<ReportedAirWindow>(), reportedAirWindows(records, "3", time))
    }
}
