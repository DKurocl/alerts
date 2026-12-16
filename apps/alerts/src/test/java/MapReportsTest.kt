package ua.olex.alerts

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import ua.olex.alerts.data.ReportSnapshot
import ua.olex.alerts.model.*

class MapReportsTest {
    private val now = Instant.parse("2026-12-01T09:00:00Z")
    private fun report(
        id: String = "sample", age: Long = 10, place: String = "Example",
        type: ThreatType = ThreatType.DRONE, guessed: Boolean = false,
        role: PointRole = PointRole.AT, confidence: Confidence = Confidence.LIKELY,
    ): TargetMark {
        val time = now.minusSeconds(age)
        val relay = RelayReport(15, listOf("@Example", "example", " ", "Example"), confidence, false, time, guessed)
        val point = ThreatPoint(place, 0.0, 0.0, null, false, role = role)
        val item = Threat(id, time, type, listOf(point), "", relay = relay)
        return TargetRules.marks(listOf(item), now, emptyList(), { Cover.ALERT }, { null }).single()
    }

    @Test fun duplicateKeysAndRepeatedTitlesKeepOnlyTheLatestPublication() {
        val rows = reportRows(listOf(report("old", 30), report("new"), report("new", 40, "Earlier"), report("other", 20, "Other")))
        assertEquals(listOf("new", "other"), rows.map { it.id })
        assertTrue(rows.first().byline(now).endsWith("1 channel"))
        assertFalse(rows.first().details(now).contains("15"))
    }

    @Test fun noAircraftGuessesOrUnverifiedRowsEvenWhenTheRegionHasAnAlert() {
        val rejected = listOf(report("a", type = ThreatType.AIRCRAFT, confidence = Confidence.CONFIRMED),
            report("b", guessed = true), report("c", confidence = Confidence.UNVERIFIED), report("d", role = PointRole.FROM))
        assertTrue(reportRows(rejected).isEmpty())
        assertFalse(reportRows(listOf(report(role = PointRole.TO))).single().canPin)
    }

    @Test fun statusDistinguishesFailedStaleAndEmptyResponses() {
        val fresh = ReportSnapshot(readAt = now, channels = 4 to 3)
        assertEquals("No reports to display", fresh.emptyTitle(now, true))
        assertEquals("Reports out of date", fresh.emptyTitle(now.plusSeconds(180), true))
        assertEquals("Reports unavailable", fresh.unavailable().emptyTitle(now, true))
        assertFalse(fresh.unavailable().sourceLine(now).contains("Air Force"))
        assertTrue(fresh.emptyTitle(now, false).contains("paused"))
    }
}
