package ua.olex.alerts.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import ua.olex.alerts.model.AlertKind
import ua.olex.alerts.model.AlertLocations
import ua.olex.alerts.model.CivilAlert
import java.io.File
import java.time.Instant

/** The public feed and alerts.in.ua together: an alert either reports is an alert, and only the feed's own data is kept where it has some. */
class TwoSourcesTest {
    private val regions = File("../../apps/alerts/src/main/assets/regions.txt").readLines()
    private val locations = AlertLocations.parse(regions.joinToString("\n"))
    private val home = "3/Хмельницький район"
    private val homeUid = regions.first { val f = it.split('|'); f[1] == "R" && f[2] == "3" && f[3] == "Хмельницький район" }.substringBefore('|')
    private fun alert(uid: String, at: String, kind: AlertKind = AlertKind.AIR) = CivilAlert("a$uid", kind, uid, null, null, Instant.parse(at), null, emptyList(), null)
    private fun feed(vararg pairs: Pair<String, String>, raions: Boolean = true) =
        JSONObject().apply { put("3", "NO_ALERT_REPORTED"); put("14", "NO_ALERT_REPORTED"); if (raions) put("r:known", "NO_ALERT_REPORTED"); pairs.forEach { (k, v) -> put(k, v) } }.toString()
    private fun merged(feed: String, vararg alerts: CivilAlert) = JSONObject(withAlertsInUa(feed, readingOf(alerts.toList(), locations)))

    @Test fun alertsInUaAddsAnAlertTheFeedHasNotShownYet() {
        val m = merged(feed(), alert(homeUid, "2026-12-10T18:00:00Z"))
        assertEquals("PARTIAL", m.getString("3"))
        assertEquals(Instant.parse("2026-12-10T18:00:00Z").toEpochMilli().toString(), m.getString("r:$home"))
        assertEquals("NO_ALERT_REPORTED", m.getString("14"))
        assertEquals("ACTIVE", merged(feed(), alert("3", "2026-12-10T18:00:00Z")).getString("3"))
    }

    @Test fun neitherSourceEndsTheOthersAlertAndTheFeedKeepsItsOwnStart() {
        // The feed still has the alert, alerts.in.ua has ended it: still an alert, with the feed's start.
        val feedAlert = feed("3" to "PARTIAL", "r:$home" to "1765386000000")
        val m = merged(feedAlert)
        assertEquals("PARTIAL", m.getString("3"))
        assertEquals("1765386000000", m.getString("r:$home"))
        assertEquals("1765386000000", merged(feedAlert, alert(homeUid, "2026-12-10T18:00:00Z")).getString("r:$home"))
        // An oblast-wide alert in the feed is not lowered by a raion alert in alerts.in.ua.
        assertEquals("ACTIVE", merged(feed("3" to "ACTIVE"), alert(homeUid, "2026-12-10T18:00:00Z")).getString("3"))
    }

    @Test fun shellingIsNotAnAirAlertAndRaionsNeedTheFeedsRaionList() {
        assertEquals("NO_ALERT_REPORTED", merged(feed(), alert(homeUid, "2026-12-10T18:00:00Z", AlertKind.SHELLING)).getString("3"))
        // An oblast-only reading says nothing about raions; alerts.in.ua does not make it look as if it did.
        assertFalse(merged(feed(raions = false), alert(homeUid, "2026-12-10T18:00:00Z")).has("r:$home"))
    }
}
