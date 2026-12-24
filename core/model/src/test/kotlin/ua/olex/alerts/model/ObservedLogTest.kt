package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ObservedLogTest {
    private val min = 60_000L

    @Test fun anAlertIsRecordedFromItsStartToItsEnd() {
        var log = ObservedLog()
        log = log.update(0, mine = false, since = null, band = null)
        log = log.update(10 * min, mine = true, since = 8 * min, band = null)
        assertEquals(8 * min, log.open)
        log = log.update(50 * min, mine = false, since = null, band = null)
        assertEquals(listOf(8 * min to 50 * min), log.periods)
        assertEquals(1, log.alertsSeen)
    }

    @Test fun aForecastIsJudgedAnHourLaterAndNotBefore() {
        var log = ObservedLog().update(0, false, null, RiskBand.RAISED)
        assertEquals(1, log.pending.size)
        log = log.update(30 * min, false, null, null)
        assertEquals(emptyMap<RiskBand, BandCount>(), log.counts)
        // An alert started 40 minutes after the forecast: a hit for the raised band.
        log = log.update(40 * min, true, null, null).update(55 * min, false, null, null).update(61 * min, false, null, null)
        assertEquals(BandCount(1, 1), log.counts[RiskBand.RAISED])
    }

    @Test fun aQuietHourCountsAsAMissAndSamplesAreSpacedFifteenMinutes() {
        var log = ObservedLog()
        for (t in 0..130 step 5) log = log.update(t * min, false, null, RiskBand.LOW)
        assertEquals(BandCount(5, 0), log.counts[RiskBand.LOW])
        assertEquals(true, log.pending.size <= 4)
    }

    @Test fun aForecastJudgedLongAfterItsHourIsDroppedNotCountedAsAMiss() {
        val log = ObservedLog().update(0, false, null, RiskBand.LOW).update(300 * min, false, null, null)
        assertEquals(emptyMap<RiskBand, BandCount>(), log.counts)
        assertEquals(0, log.pending.size)
    }

    @Test fun theLogForgetsAlertsOlderThanFourMonths() {
        val day = 24 * 60 * min
        var log = ObservedLog().update(0, true, null, null).update(1 * min, false, null, null)
        log = log.update(130 * day, false, null, null)
        assertEquals(0, log.periods.size)
    }

    @Test fun priorAndObservationsAreBlended() {
        assertEquals(0.08, BandCount().rate(0.08), 1e-9)
        assertEquals((0.08 * 60 + 30) / 160.0, BandCount(100, 30).rate(0.08), 1e-9)
    }

    @Test fun theRecordCountsRecentAlertsAndTheTimeSinceTheLast() {
        val day = 24 * 60 * min
        val log = ObservedLog(listOf(0L to 30 * min, 20 * day to 20 * day + 30 * min, 38 * day to 38 * day + 30 * min))
        val home = log.home(40 * day)
        assertEquals(HomeRecord(week = 1, month = 2, daysSeen = 40.0, minutesSince = 2 * 24 * 60 - 30.0), home)
        assertEquals(HomeRecord(), ObservedLog().home(40 * day))
        // An alert that this calm reading is about to close has only just ended.
        assertEquals(0.0, log.copy(open = 40 * day - 10 * min).home(40 * day).minutesSince!!, 0.0)
    }

    @Test fun aNewModelStartsItsOwnCountsAndKeepsTheAlerts() {
        val log = ObservedLog(listOf(1L to 2L), 0, mapOf(RiskBand.LOW to BandCount(100, 9)), listOf(5L to RiskBand.LOW), 5, "2026-09-07")
        val next = log.forModel("2026-12-23")
        assertEquals(log.periods, next.periods)
        assertEquals(emptyMap<RiskBand, BandCount>(), next.counts)
        assertEquals("2026-12-23", next.update(10 * min, false, null, RiskBand.LOW).model)
        assertEquals(log, log.forModel("2026-09-07"))
    }
}
