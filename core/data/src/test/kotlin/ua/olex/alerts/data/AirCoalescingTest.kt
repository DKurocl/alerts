package ua.olex.alerts.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** When a civil read may be skipped because another one has just begun. */
class AirCoalescingTest {
    private val t = Instant.parse("2026-12-21T20:00:00Z")

    @Test fun ordinaryReadsKeepTheirWindows() {
        assertFalse(airCoalesced(null, t, force = false, after = null))
        assertTrue(airCoalesced(t, t.plusSeconds(29), force = false, after = null))
        assertFalse(airCoalesced(t, t.plusSeconds(30), force = false, after = null))
        assertTrue(airCoalesced(t, t.plusSeconds(4), force = true, after = null))
        assertFalse(airCoalesced(t, t.plusSeconds(5), force = true, after = null))
        assertFalse("a clock set back", airCoalesced(t, t.minusSeconds(1), force = false, after = null))
    }

    @Test fun relayPushesAreTrustedOnlyWhileItsSourcesAnswer() {
        val ms = t.toEpochMilli()
        assertTrue(relayAlertsHealthy(ms - 2_000, ms - 30_000, t))
        assertFalse("the loop stopped", relayAlertsHealthy(ms - 200_000, ms - 30_000, t))
        assertFalse("no source answered for four minutes", relayAlertsHealthy(ms - 2_000, ms - 240_000, t))
    }

    @Test fun aPushIsCoveredOnlyByAReadBegunAfterItArrived() {
        // A read began, then a push came two seconds later: that read may predate the change, so the push reads again.
        assertFalse(airCoalesced(t, t.plusSeconds(3), force = true, after = t.plusSeconds(2)))
        // A read that began after the push already saw at least what the push reports.
        assertTrue(airCoalesced(t.plusSeconds(3), t.plusSeconds(4), force = true, after = t.plusSeconds(2)))
        assertTrue(airCoalesced(t, t.plusSeconds(1), force = true, after = t))
        assertFalse(airCoalesced(null, t, force = true, after = t))
    }
}
