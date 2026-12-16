package ua.olex.alerts

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.data.RelayHealth

/** When the relay's pushes let the phone check less: the two decisions the battery saving rests on. */
class PushCoverTest {
    @Test fun pushesCanOnlyRequestACivilOrScheduleRefresh() {
        val topic = "/topics/$CIVIL_TOPIC"
        assertEquals(PushRefresh.CIVIL, refreshFromPush(topic, "civil_refresh"))
        assertEquals(PushRefresh.OUTAGE, refreshFromPush(topic, "outage_refresh"))
        listOf(null, "target_near", "", "unknown").forEach { assertEquals(null, refreshFromPush(topic, it)) }
        assertEquals(null, refreshFromPush("/topics/other", "civil_refresh"))
        assertEquals(null, refreshFromPush(null, "outage_refresh"))
    }

    private val hour = 3_600_000L

    @Test fun civilRefreshRetriesWhenALiveHintBeatsTheFeedOrAPollGotInFirst() {
        val t = 5_000_000L
        assertFalse(retryCivilRefresh(true, 0, t, t))
        assertTrue(retryCivilRefresh(false, 0, t, t + 1_000))
        assertTrue(retryCivilRefresh(false, 1, t, t + 16_000))
        assertFalse(retryCivilRefresh(false, 2, t, t + 46_000))
        assertFalse(retryCivilRefresh(false, 0, t, t + 121_000))
        assertFalse(retryCivilRefresh(false, 0, 0L, t))
        assertTrue(retryCivilRefresh(null, 0, t, t))
        assertFalse(retryCivilRefresh(null, 4, t, t))
    }

    @Test fun liveSlowsDownOnlyWhenCalmAndBackedByPush() = runBlocking {
        var asked = 0
        assertEquals(30_000L, AlertPolling.liveInterval(calm = false) { asked++; true })
        assertEquals("the relay is not even asked while something is near", 0, asked)
        assertEquals(120_000L, AlertPolling.liveInterval(calm = true) { true })
        assertEquals(45_000L, AlertPolling.liveInterval(calm = true) { false })
    }

    @Test fun theOutageSourcesAreLeftToTheRelayOnlyWhileItsWatchWorks() {
        val now = 100 * hour
        val good = RelayHealth(alerts = true, outages = true)
        assertTrue(AlertPolling.outagesCovered(good, subscribed = true, lastReadMillis = now - hour, nowMillis = now))
        assertFalse("three hours at most", AlertPolling.outagesCovered(good, true, now - 3 * hour, now))
        assertFalse("never read", AlertPolling.outagesCovered(good, true, 0, now))
        assertFalse("no confirmed topic", AlertPolling.outagesCovered(good, false, now - hour, now))
        assertFalse("the watch is down", AlertPolling.outagesCovered(RelayHealth(alerts = true, outages = false), true, now - hour, now))
        assertFalse("Saver: no relay asked", AlertPolling.outagesCovered(null, true, now - hour, now))
        assertFalse("a clock set back", AlertPolling.outagesCovered(good, true, now + hour, now))
    }
}
