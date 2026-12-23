package ua.olex.alerts

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.olex.alerts.data.RelayHealth

/** When the relay's pushes let the phone check less: the two decisions the battery saving rests on. */
class PushCoverTest {
    @Test fun pushesCanOnlyRequestARead() {
        val topic = "/topics/$CIVIL_TOPIC"
        assertEquals(PushRefresh.CIVIL, refreshFromPush(topic, "civil_refresh"))
        assertEquals(PushRefresh.OUTAGE, refreshFromPush(topic, "outage_refresh"))
        assertEquals(PushRefresh.RELAY, refreshFromPush(topic, "relay_refresh"))
        listOf(null, "target_near", "", "unknown").forEach { assertEquals(null, refreshFromPush(topic, it)) }
        assertEquals(null, refreshFromPush("/topics/other", "civil_refresh"))
        assertEquals(null, refreshFromPush(null, "outage_refresh"))
    }

    private val hour = 3_600_000L

    @Test fun aFailedReadIsRetriedAndAnUnchangedOneIsReadAgainInTheSameWork() {
        assertTrue(retryCivilRefresh(null, 0))
        assertFalse(retryCivilRefresh(null, 4))
        assertFalse("a read that worked is not a failure", retryCivilRefresh(false, 0))
        assertFalse(retryCivilRefresh(true, 0))
        val t = 5_000_000L
        assertTrue(keepReading(false, t, t + 1_000))
        assertTrue("the feed may lag a minute or more", keepReading(false, t, t + 120_000))
        assertFalse("three minutes after the relay saw it", keepReading(false, t, t + 181_000))
        assertFalse("the change is seen", keepReading(true, t, t + 1_000))
        assertFalse("a failed read goes to the retries", keepReading(null, t, t + 1_000))
        assertFalse("no time from the relay", keepReading(false, 0L, t))
        assertEquals(120_000L, FEED_LAG_PAUSES.sum())
    }

    @Test fun theSubscriptionIsConfirmedAgainOnceADay() {
        val day = 86_400_000L
        val now = 100 * day
        assertTrue("never confirmed", PushTopic.renewDue(null, now))
        assertFalse(PushTopic.renewDue(now - day + 1, now))
        assertTrue(PushTopic.renewDue(now - day, now))
        assertTrue("a clock set back", PushTopic.renewDue(now + 1, now))
    }

    @Test fun pushModeComparesWithItsOwnFifteenMinuteReadings() {
        assertEquals(ua.olex.alerts.data.PollMode.SAVER, AlertPolling.baselineMode(ua.olex.alerts.data.PollMode.PUSH))
        assertEquals(ua.olex.alerts.data.PollMode.LIVE, AlertPolling.baselineMode(ua.olex.alerts.data.PollMode.LIVE))
        assertEquals(ua.olex.alerts.data.PollMode.SAVER, AlertPolling.baselineMode(ua.olex.alerts.data.PollMode.SAVER))
        assertEquals(ua.olex.alerts.data.PollMode.OFF, AlertPolling.baselineMode(ua.olex.alerts.data.PollMode.OFF))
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
