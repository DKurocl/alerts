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
        angle: Double? = null, lon: Double? = 0.0, uid: String? = null,
    ): TargetMark {
        val time = now.minusSeconds(age)
        val relay = RelayReport(15, listOf("@Example", "example", " ", "Example"), confidence, false, time, guessed)
        val point = ThreatPoint(place, lon, 0.0, uid, false, role = role)
        val item = Threat(id, time, type, listOf(point), "", heading = angle, relay = relay)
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

    @Test fun everyCardinalAndIntercardinalHasItsOwnOrientation() {
        val names = listOf("North", "Northeast", "East", "Southeast", "South", "Southwest", "West", "Northwest")
        names.forEachIndexed { index, label ->
            val angle = index * 45.0
            val row = reportRows(listOf(report(angle = angle))).single()
            assertEquals(label, row.direction.label)
            assertEquals(angle.toFloat(), row.direction.rotation)
            assertTrue(row.caption(now).contains(row.direction.description))
            assertTrue(row.summary(now).contains("Unverified position"))
            assertTrue(row.summary(now).contains(row.direction.description))
        }
        assertEquals(ReportDirection.NORTH, ReportDirection.from(360.0))
        assertEquals(ReportDirection.NORTH_EAST, ReportDirection.from(22.5))
        for (invalid in listOf(null, -1.0, Double.NaN, 360.01, Double.POSITIVE_INFINITY)) {
            assertEquals(ReportDirection.UNKNOWN, ReportDirection.from(invalid))
            assertNull(ReportDirection.from(invalid).rotation)
        }
    }

    @Test fun simultaneousContradictionsAndMissingDirectionsAreOrderIndependent() {
        val left = report("a", angle = 270.0)
        val right = report("b", angle = 90.0)
        val absent = report("c")
        for ((inputs, expected) in listOf(
            listOf(left, right) to ReportDirection.MIXED,
            listOf(left, absent) to ReportDirection.UNKNOWN,
            listOf(left, right, report("fresh", age = 2)) to ReportDirection.UNKNOWN,
            listOf(absent, report("fresh", age = 2, angle = 0.0)) to ReportDirection.NORTH,
        )) {
            val result = reportRows(inputs).single()
            val reversed = reportRows(inputs.reversed()).single()
            assertEquals(expected, result.direction)
            assertEquals(result.direction, reversed.direction)
            assertEquals(result.id, reversed.id)
        }
    }

    @Test fun onlyAnExplicitLocalityCanBePinnedAndSimilarNamesStaySeparate() {
        val rows = reportRows(listOf(report("a"), report("a"), report("b", lon = 1.0),
            report("c", type = ThreatType.JET_DRONE), report("d", role = PointRole.TO),
            report("e", uid = "22"), report("f", role = PointRole.FROM)))
        assertEquals(5, rows.size)
        assertEquals(setOf("a", "b", "c"), rows.filter { it.canPin }.map { it.id }.toSet())
        assertTrue(rows.single { it.id == "d" }.title.contains("Toward"))
    }
}
