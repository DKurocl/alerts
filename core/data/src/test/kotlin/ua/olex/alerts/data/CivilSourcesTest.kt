package ua.olex.alerts.data

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import ua.olex.alerts.model.AirAlertState

class CivilSourcesTest {
    private val now = Instant.parse("2026-12-01T09:00:00Z")

    @Test fun historyThrottlingDoesNotBlockThePublicFeed() {
        val limits = CivilBackoff()
        limits.pauseToken(now, 120)
        assertFalse(limits.publicPaused(now))
        assertTrue(limits.tokenPaused(now.plusSeconds(119)))
        limits.pausePublic(now, 300)
        assertFalse(limits.tokenPaused(now.plusSeconds(120)))
        assertTrue(limits.publicPaused(now.plusSeconds(120)))
        assertFalse(limits.publicPaused(now.plusSeconds(300)))
        assertFalse(limits.publicPaused(now.minusSeconds(86400)))
    }

    @Test fun cachedSourceIsIndependentOfDistrictDetail() {
        val legacy = AirRow("current", """{"3":"ACTIVE","r:known":"NO_ALERT_REPORTED"}""", 0, null)
        assertNull(legacy.toSnapshot().provider)
        for (provider in CivilProvider.entries) {
            val row = legacy.copy(payload = legacy.payload.dropLast(1) + ""","provider":"$provider"}""")
            val snapshot = row.toSnapshot()
            assertEquals(provider, snapshot.provider)
            assertEquals(mapOf("3" to AirAlertState.ACTIVE), snapshot.states)
            assertEquals(emptyMap<String, Instant?>(), snapshot.activeRaions)
        }
    }

    @Test fun failedReadDoesNotKeepTheOldAttributionOrBorrowANewClock() {
        val snapshot = ReportSnapshot(readAt = now, channels = 8 to 7)
        assertTrue(snapshot.current(now.plusSeconds(120)))
        assertFalse(snapshot.current(now.plusSeconds(121)))
        assertTrue(snapshot.current(now.minusSeconds(55)))
        assertFalse(snapshot.current(now.minusSeconds(121)))
        val failed = snapshot.unavailable()
        assertFalse(failed.current(now))
        assertNull(failed.channels)
        assertEquals(now, failed.readAt)
    }
}
