package ua.olex.alerts.relay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TelegramPauseTest {
    private val now = Instant.parse("2026-12-23T17:00:00Z")

    @Test fun noChannelIsReadWhileTelegramAsksToWait() {
        // The channel's turn has come, but a 429 asked for another 40 s: the read waits.
        assertFalse(channelDue(now, now.minusSeconds(10), now.plusSeconds(40)))
    }

    @Test fun readsResumeWhenThePauseEnds() {
        assertTrue(channelDue(now, now.minusSeconds(10), now.minusSeconds(1)))
        assertTrue(channelDue(now, now, Instant.EPOCH))
        assertFalse(channelDue(now, now.plusSeconds(5), Instant.EPOCH))
    }
}
