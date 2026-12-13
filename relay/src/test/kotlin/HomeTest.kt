package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Test
import ua.olex.alerts.model.AlertKind
import ua.olex.alerts.model.AlertLocations
import ua.olex.alerts.model.CivilAlert
import java.io.File
import java.time.Instant

class HomeTest {
    private val locations = AlertLocations.parse(File("../apps/alerts/src/main/assets/regions.txt").readText())
    private fun uid(name: String, kind: String) = File("../apps/alerts/src/main/assets/regions.txt").readLines()
        .first { val f = it.split('|'); f[1] == kind && f[2] == "3" && (f[3] == name || f[4] == name) }.substringBefore('|')
    private fun alert(uid: String, at: String, kind: AlertKind = AlertKind.AIR) =
        CivilAlert("a$uid", kind, uid, null, null, Instant.parse(at), null, emptyList(), null)

    @Test fun overlappingWarningsKeepTheEarliestStartAndTheHighestPublishedLevel() {
        val yellow = alert("3", "2026-12-10T18:00:00Z").copy(level = ua.olex.alerts.model.AirAlertLevel.YELLOW)
        val red = alert(uid("Хмельницький район", "R"), "2026-12-10T18:05:00Z").copy(level = ua.olex.alerts.model.AirAlertLevel.RED)
        for (rows in listOf(listOf(yellow, red), listOf(red, yellow))) {
            val result = home(rows, locations)
            assertEquals("RED", result.district)
            assertEquals(yellow.startedAt, result.onset)
        }
    }

    @Test fun theHomeRaionIsUnderAlertWhenTheOblastItOrAHromadaInItIs() {
        val raion = uid("Хмельницький район", "R")
        val otherRaion = uid("Шепетівський район", "R")
        assertEquals("CLEAR", home(emptyList(), locations).district)
        assertEquals("NO_ALERT_REPORTED", home(emptyList(), locations).province)
        assertEquals("ACTIVE" to "ACTIVE", home(listOf(alert("3", "2026-12-10T18:00:00Z")), locations).let { it.district to it.province })
        home(listOf(alert(raion, "2026-12-10T18:00:00Z")), locations).let {
            assertEquals("ACTIVE" to "PARTIAL", it.district to it.province)
            assertEquals(Instant.parse("2026-12-10T18:00:00Z"), it.onset)
        }
        // Another raion of the oblast: partial for the oblast, clear at home.
        assertEquals("CLEAR" to "PARTIAL", home(listOf(alert(otherRaion, "2026-12-10T18:00:00Z")), locations).let { it.district to it.province })
        // Shelling is not an air alert.
        assertEquals("CLEAR", home(listOf(alert(raion, "2026-12-10T18:00:00Z", AlertKind.SHELLING)), locations).district)
    }
}
