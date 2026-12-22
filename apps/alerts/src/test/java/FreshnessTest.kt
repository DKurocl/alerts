package ua.olex.alerts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.PollMode
import java.time.Duration
import java.time.Instant

class FreshnessTest {
    private val now = Instant.parse("2026-12-02T14:52:00Z")
    private fun read(ago: Duration) = AirSnapshot(emptyMap(), now.minus(ago))

    @Test fun aReadingTakenSinceTheLastClockTickIsFresh() {
        assertTrue(read(Duration.ofSeconds(-40)).isFresh(now, PollMode.LIVE))
    }

    @Test fun aReadingFromTheFutureBeyondClockSkewIsNotTrusted() {
        assertFalse(read(Duration.ofMinutes(-10)).isFresh(now, PollMode.LIVE))
    }

    @Test fun liveGoesStaleAfterFourMinutesAndSaverAfterTwenty() {
        assertTrue(read(Duration.ofMinutes(3)).isFresh(now, PollMode.LIVE))
        assertFalse(read(Duration.ofMinutes(5)).isFresh(now, PollMode.LIVE))
        assertTrue(read(Duration.ofMinutes(15)).isFresh(now, PollMode.SAVER))
        assertFalse(read(Duration.ofMinutes(25)).isFresh(now, PollMode.SAVER))
    }

    @Test fun pushReadsEveryFifteenMinutesLikeSaver() {
        assertTrue(read(Duration.ofMinutes(15)).isFresh(now, PollMode.PUSH))
        assertFalse(read(Duration.ofMinutes(25)).isFresh(now, PollMode.PUSH))
    }
}
