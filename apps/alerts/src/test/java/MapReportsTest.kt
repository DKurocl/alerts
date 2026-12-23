package ua.olex.alerts

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import ua.olex.alerts.data.ReportSnapshot
import ua.olex.alerts.model.*

class MapReportsTest {
    private val now = Instant.parse("2026-12-01T09:00:00Z")
    @Test fun detailsDistinguishSnapshotsWithinOneMinuteAndPreserveYesterday() {
        val earlier = ReportSnapshot(readAt = now.plusSeconds(3), neptun = true)
        val later = earlier.copy(readAt = now.plusSeconds(39))
        val check = now.plusSeconds(44)
        assertEquals("Report snapshot 11:00:03", earlier.sourceLine(check))
        assertEquals("Report snapshot 11:00:39", later.sourceLine(check))
        assertEquals("Update failed · Last read 11:00:39", later.unavailable().sourceLine(check))
        assertEquals("11:00", check.clock())
        val beforeMidnight = Instant.parse("2026-12-01T21:59:56Z")
        assertEquals(beforeMidnight.dayClock(), beforeMidnight.reportTime(beforeMidnight.plusSeconds(8)))
        assertEquals("Waiting for report sources", ReportSnapshot(neptun = true).sourceLine(check))
    }

    @Test fun publishedIdsSurviveEvenAtOnePlaceAndAdvisoriesStayInTheList() {
        val sources = RelayReport(3, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false)
        val a = Threat("a", now, ThreatType.FPV, listOf(ThreatPoint("Test", 1.0, 2.0, null, false)), "", relay = sources)
        val b = Threat("b", now, a.type, a.points, "", relay = sources)
        val notice = Threat("z", now, ThreatType.AIRCRAFT, listOf(ThreatPoint("Region", null, null, null, false)), "",
            relay = RelayReport(null, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false, advisory = true))
        val rows = neptunRows(listOf(a, b, a, notice), now)
        assertEquals(listOf("a", "b", "z"), rows.map { it.id })
        assertEquals(2, rows.count { it.canPin })
        assertTrue(rows.first().title.contains("×3"))
        assertEquals("2 on map · 1 in list only", ReportCounts(rows).breakdown)
        assertEquals("3 reports · 1 without a count\n0 with course · 3 without", ReportCounts(rows).summary)
        assertNull(reportRows(listOf(report("legacy"))).single().statedSize)
        assertTrue(rows.last().title.contains("Advisory"))
        assertFalse(rows.first().caption(now).contains("NEPTUN"))
        assertTrue(ReportSnapshot(readAt = now, neptun = true).sourceLine(now).startsWith("Report snapshot "))
        assertTrue(rows.first().summary(now).startsWith("Last reported position"))
        assertTrue(rows.last().summary(now).startsWith("Advisory only"))
    }

    @Test fun trackedTargetsSitAtTheirEstimateKeepTheirRouteAndExactCourse() {
        val sample = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":3,"provider":"NEPTUN","generated":1,"channels":92,"answering":90,
            "targets":[
                {"id":"f1","type":"JET_DRONE","count":3,"lat":49.0,"lon":30.5,"place":"Баришівка","approaching":false,"region":false,
                    "heading":97,"to":{"name":"Яготин","lat":50.25,"lon":31.77},"est":[49.01,30.6],"speed":420,"first":1,"updated":1,
                    "confidence":"HIGH","official":true,"sources":["kpszsu","NEPTUN"],"trail":[[49.0,30.0,1],[49.0,30.5,1]]},
                {"id":"f2","type":"DRONE","lat":50.0,"lon":31.0,"place":"Ніжин","approaching":true,"region":false,"heading":12,
                    "first":1,"updated":1,"confidence":"MEDIUM","official":false,"sources":["RadarChernihiv","NEPTUN"],"trail":[[49.6,30.9,1]]},
                {"id":"f3","type":"JET_DRONE","lat":49.5,"lon":36.5,"place":"Чугуїв","approaching":false,"region":false,"heading":200,
                    "first":1,"updated":1,"confidence":"MEDIUM","official":false,"sources":["cxidua"],"trail":[[49.5,36.5,1]]},
                {"id":"neptun:b","type":"BOMB","guessed":false,"place":"Sumy","updated":1,"first":1,"approaching":false,"advisory":false,
                    "region":true,"confidence":"LOW","official":false,"sources":["NEPTUN"],"trail":[]}
            ]}""")
        assertTrue(sample.neptun)
        val rows = fusedRows(sample.threats, now)
        assertEquals(listOf("relay:f1", "relay:f2", "relay:f3", "relay:neptun:b"), rows.map { it.id })
        val jet = rows[0]
        assertEquals(30.6 to 49.01, jet.pin)
        assertEquals(31.77 to 50.25, jet.toward)
        assertEquals(97f, jet.heading)
        assertTrue(jet.estimated)
        assertTrue(jet.title.contains("×3"))
        assertTrue(jet.summary(now).startsWith("Estimated position"))
        // The card names the channels; NEPTUN is credited in About, never on the map, and a NEPTUN-only target names nobody.
        assertTrue(jet.details(now).contains("kpszsu"))
        rows.forEach { assertFalse(it.details(now).contains("NEPTUN", ignoreCase = true)) }
        assertEquals("×3", ReportStack(listOf(jet)).badge)
        // Where a jet drone reported minutes ago may be: the circle that held three of four next reports on a recorded night.
        assertEquals(14.0, jet.uncertaintyKm(java.time.Instant.ofEpochMilli(1).plusSeconds(120)))
        assertEquals(40.0, jet.uncertaintyKm(java.time.Instant.ofEpochMilli(1).plusSeconds(1200)))
        // Two tracked targets at one spot are one group of about four drones, not "2".
        assertEquals("~4", ReportStack(listOf(jet, rows[1])).badge)
        assertEquals(97f, ReportStack(listOf(jet)).heading)
        // Heading to Nizhyn: the mark stays at the last place it was reported at, the destination is where its line points.
        val drone = rows[1]
        assertEquals(30.9 to 49.6, drone.pin)
        assertEquals(31.0 to 50.0, drone.toward)
        assertTrue(drone.summary(now).contains("Heading to place"))
        // Only one channel: drawn while no official alert map says the place is calm, listed when it does.
        assertTrue(rows[2].canPin)
        assertFalse(rows[3].canPin)
        val calm = fusedRows(sample.threats, now) { if (it.lon == 36.5) Cover.CLEAR else Cover.ALERT }
        assertFalse(calm.single { it.id == "relay:f3" }.canPin)
        assertTrue(calm.single { it.id == "relay:f1" }.canPin)
        assertEquals("4 targets", ReportCounts(rows).title)
        assertTrue(jet.alpha(now) > drone.alpha(now))
        assertTrue(ReportSnapshot(sample.threats, readAt = now, neptun = true).sourceLine(now).startsWith("Tracked from public channels"))
    }

    @Test fun theHomeChannelsClearSkyShowsOnlyDuringTheAlertItBelongsTo() {
        val since = now.minusSeconds(300)
        val feed = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":3,"generated":${now.toEpochMilli()},"channels":92,"answering":90,
            "sky":{"since":${since.toEpochMilli()},"level":"CLEAR","source":"khmlv"},"targets":[]}""")
        val snapshot = ReportSnapshot(feed.threats, readAt = now)
        val sky = requireNotNull(snapshot.homeSky(now, now.minusSeconds(1800)))
        assertTrue(sky.clear)
        assertTrue(sky.short.startsWith("Sky clear for now since"))
        // A word from before this alert began, no alert, or an old reading: nothing.
        assertNull(snapshot.homeSky(now, now.minusSeconds(60)))
        assertNull(snapshot.homeSky(now, null))
        assertNull(snapshot.copy(readAt = now.minusSeconds(600)).homeSky(now, now.minusSeconds(1800)))
        // The entry never becomes a target.
        assertTrue(fusedRows(feed.threats, now).isEmpty())
    }

    @Test fun aTargetSaidToHeadForHomeShowsOnTopOfTheHomeAlert() {
        val t = now.minusSeconds(120).toEpochMilli()
        val feed = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":3,"generated":${now.toEpochMilli()},"channels":92,"answering":90,"targets":[
                {"id":"f1","type":"DRONE","lat":49.80,"lon":27.60,"place":"North","heading":220,
                    "to":{"name":"Home","lat":49.42,"lon":26.98},"first":$t,"updated":$t,"confidence":"MEDIUM","official":false,
                    "sources":["a","b"],"trail":[[49.80,27.60,$t]]},
                {"id":"f2","type":"DRONE","lat":48.50,"lon":35.00,"place":"Far","heading":270,"first":$t,"updated":$t,
                    "confidence":"HIGH","official":true,"sources":["a"],"trail":[[48.50,35.00,$t]]}]}""")
        val snapshot = ReportSnapshot(feed.threats, readAt = now)
        val home = { lon: Double, lat: Double -> lon in 26.8..27.2 && lat in 49.3..49.6 }
        val threat = requireNotNull(snapshot.homeThreat(now, now.minusSeconds(1800), home))
        assertEquals(false, threat.inside)
        assertEquals("Attack drone reported heading here", threat.status)
        // Only during the alert it came in, and never from a course alone.
        assertNull(snapshot.homeThreat(now, now.minusSeconds(60), home))
        assertNull(snapshot.homeThreat(now, null, home))
        assertNull(snapshot.homeThreat(now, now.minusSeconds(1800)) { lon, lat -> lon in 27.5..27.7 && lat in 49.0..49.3 })
    }

    @Test fun theRelaysWordOnTheRouteShowsInTheCardAndOnTheHomeLine() {
        val t = now.minusSeconds(120).toEpochMilli()
        fun target(id: String, route: String?, at: Long = t) = """{"id":"$id","type":"JET_DRONE","lat":49.90,"lon":28.60,"place":"Berdychiv",
            "heading":85,${route?.let { "\"route\":\"$it\"," }.orEmpty()}"first":$at,"updated":$at,"confidence":"HIGH","official":true,"sources":["a"],
            "trail":[[49.90,28.60,$at]]}"""
        fun feed(vararg targets: String) = ReportSnapshot(ua.olex.alerts.sources.RelayTargets.parse("""{"version":3,"generated":${now.toEpochMilli()},
            "channels":92,"answering":90,"targets":[${targets.joinToString(",")}]}""").threats, readAt = now)
        val rows = fusedRows(feed(target("in", "INTO"), target("off", "AWAY"), target("open", "UNCLEAR"), target("none", null)).items, now)
            .associateBy { it.id.removePrefix("relay:") }
        assertTrue(rows.getValue("in").summary(now).contains("Reported heading into the oblast"))
        assertTrue(rows.getValue("off").summary(now).contains("Course away from the oblast"))
        // Flying away is never written as safe.
        assertTrue(rows.getValue("off").details(now).contains("It can still turn."))
        assertFalse(rows.getValue("open").summary(now).contains("oblast"))
        assertTrue(rows.getValue("open").details(now).contains("Not clear if it will enter Khmelnytskyi oblast."))
        assertFalse(rows.getValue("none").details(now).contains("oblast"))
        // The home line counts only what is said to come in, and only from a fresh file and recent reports.
        assertEquals("1 target reported heading into the oblast", feed(target("a", "INTO"), target("b", "AWAY")).headingIntoOblast(now))
        assertEquals("2 targets reported heading into the oblast", feed(target("a", "INTO"), target("b", "INTO")).headingIntoOblast(now))
        assertNull(feed(target("a", "AWAY"), target("b", "UNCLEAR")).headingIntoOblast(now))
        assertNull(feed(target("a", "INTO", now.minusSeconds(1000).toEpochMilli())).headingIntoOblast(now))
        assertNull(feed(target("a", "INTO")).copy(readAt = now.minusSeconds(600)).headingIntoOblast(now))
    }

    @Test fun aGroupWithACourseAndNoPointKeepsItsArrowAndStaysInTheList() {
        val sample = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":2,"provider":"NEPTUN","generated":1,"channels":1,"answering":1,
            "targets":[
                {"id":"one","type":"DRONE","place":"Example","approaching":true,"region":true,"count":4,
                    "heading":0,"updated":1,"sources":["NEPTUN"]},
                {"id":"two","type":"DRONE","place":"Example","heading":270,"region":true,"updated":1,"sources":["NEPTUN"]},
                {"id":"three","type":"DRONE","place":"Example","approaching":true,"advisory":true,
                    "heading":270,"updated":1,"sources":["NEPTUN"]}
            ]}""")
        val rows = neptunRows(sample.threats, now)
        assertTrue(rows.none { it.canPin })
        assertEquals("3 in list only", ReportCounts(rows).breakdown)
        assertEquals("1 report gives only a destination.", ReportCounts(rows).locationNote)
        assertEquals("1 in list only", ReportCounts(rows.take(1)).breakdown)
        assertTrue(rows[0].summary(now).startsWith("Destination only"))
        assertTrue(rows[1].summary(now).startsWith("Area only"))
        assertTrue(rows[2].summary(now).startsWith("Advisory only"))
        assertNull(ReportCounts(listOf(rows.last())).locationNote)
        assertEquals("3 reports · 2 without a count\n1 with course · 2 without", ReportCounts(rows).summary)
        assertEquals(ReportDirection.NORTH, rows.first().direction)
        assertTrue(rows.first().caption(now).contains("Est. north"))
        assertTrue(rows.drop(1).all { it.direction == ReportDirection.UNKNOWN })
    }

    @Test fun destinationsExplainTheDifferenceBetweenTheReportListAndTheMap() {
        val meta = RelayReport(null, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false)
        val place = ThreatPoint("Example", 1.0, 2.0, null, false)
        val destination = ThreatPoint("Example", null, null, null, false, role = PointRole.TO)
        val items = listOf(place, destination, destination).mapIndexed { i, point ->
            Threat("$i", now, ThreatType.DRONE, listOf(point), "", relay = meta)
        }
        val rows = neptunRows(items, now)
        assertEquals("1 on map · 2 in list only", ReportCounts(rows).breakdown)
        assertEquals("2 reports give only a destination.", ReportCounts(rows).locationNote)
        assertEquals("2 in list only", ReportCounts(rows.drop(1)).breakdown)
    }

    @Test fun categoryTotalsAndTheListSplitCountTheSameUnitsForLargeGroups() {
        // Synthetic quantities only. The number of rows does not determine the map split.
        val items = List(70) { i ->
            val meta = RelayReport(if (i < 48) 2 else 1, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false)
            val place = if (i < 24) ThreatPoint("Example", 1.0, 2.0, null, false)
                else ThreatPoint("Example", null, null, null, false, role = PointRole.TO)
            Threat("sample-$i", now, if (i == 69) ThreatType.BOMB else ThreatType.DRONE,
                listOf(place), "", relay = meta)
        }
        val counts = ReportCounts(neptunRows(items + items.last(), now))
        assertEquals(118L, counts.statedTotal)
        assertEquals(70L, counts.total)
        assertEquals(mapOf(ThreatType.DRONE to 69L, ThreatType.BOMB to 1L), counts.types)
        assertEquals("24 on map · 46 in list only", counts.breakdown)
        assertEquals(0L, counts.directed)
        assertEquals("24 on map · 0 with course\n46 in list only · 0 with course", counts.courseBreakdown)
    }

    @Test fun unknownGroupSizesDoNotInventTenExtraObjects() {
        val items = List(11) { i ->
            val meta = RelayReport(if (i == 0) 2 else null, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false)
            Threat("sample-$i", now, ThreatType.DRONE, listOf(ThreatPoint("Example", 1.0, 2.0, null, false)), "",
                heading = if (i < 3) 0.0 else null, relay = meta)
        }
        val rows = neptunRows(items + items.first(), now)
        assertEquals("11 reports · 10 without a count\n3 with course · 8 without", ReportCounts(rows).summary)
        assertEquals("11 on map", ReportCounts(rows).breakdown)
        val counts = ReportCounts(rows)
        assertEquals(mapOf(ThreatType.DRONE to 11L), counts.types)
        assertEquals(11L, counts.mapped)
        assertEquals(3L, counts.directed)
        assertNull(counts.statedTotal)
        assertEquals(2L, rows.first().statedSize)
        assertEquals("1 report · Group size 2\n1 with course · 0 without", ReportCounts(rows.take(1)).summary)
        assertEquals("1 report · Count unspecified\n1 with course · 0 without", ReportCounts(rows.drop(1).take(1)).summary)
    }

    @Test fun missingZeroExplicitOneAndLargeValuesRemainDifferentAcrossRefreshes() {
        fun row(id: String, size: Int?, secondsAgo: Long = 0) =
            Threat(id, now.minusSeconds(secondsAgo), ThreatType.DRONE,
                listOf(ThreatPoint("Sample", 1.0, 2.0, null, false)), "",
                relay = RelayReport(size, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false))
        val items = listOf(row("a", null), row("b", 0), row("c", 1), row("d", -5), row("a", 7, 1))
        for (order in listOf(items, items.reversed(), items + items)) {
            val rows = neptunRows(order, now)
            val summary = ReportCounts(rows)
            assertEquals(4L, summary.total)
            assertEquals("4", ReportStack(rows).countLabel)
            assertEquals("4 reports · 3 without a count", summary.header)
            assertEquals(1, rows.count { it.title.contains("×1") })
            assertEquals(1L, rows.mapNotNull { it.statedSize }.single())
            assertNull(summary.statedTotal)
        }
        val allKnown = neptunRows(listOf(row("x", Int.MAX_VALUE), row("y", Int.MAX_VALUE)), now)
        assertEquals(2L * Int.MAX_VALUE, ReportCounts(allKnown).statedTotal)
        assertEquals("2 reports · Sum of sizes 4294967294", ReportCounts(allKnown).header)
        assertTrue(allKnown.first().details(now).contains("Reported group size · 2147483647"))
        assertEquals("2", ReportStack(allKnown).countLabel)
    }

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

    @Test fun separateExplicitMentionsKeepIndependentEligibilityAndNeverInheritOneHeading() {
        val a = report(place = "First", lon = 1.0).at
        val b = report(place = "Second", lon = 2.0).at
        val toward = report(role = PointRole.TO).at
        val origin = report(role = PointRole.FROM).at
        val post = Threat("source", now, ThreatType.DRONE, listOf(origin, a, b, b, toward), "Test", heading = 90.0)
        val items = placeMentions(listOf(post, post))
        assertEquals(listOf(a, b), items.map { it.points.single() })
        assertEquals(2, items.distinctBy { it.id }.size)
        assertTrue(items.all { it.heading == null })
        val marks = TargetRules.marks(items, now, emptyList(), { if (it == a) Cover.CLEAR else Cover.ALERT }, { null })
        assertEquals(b, reportRows(marks).single().mark.at)
        val update = Threat("source", now.plusSeconds(1), ThreatType.DRONE, listOf(toward), "Correction")
        assertEquals(listOf(update), placeMentions(listOf(post, update)))
    }

    @Test fun countsAreForRecordsNotEstimatedGroupSizes() {
        val rows = reportRows(listOf(report("one"), report("two"), report("destination", role = PointRole.TO),
            report("weak", confidence = Confidence.UNVERIFIED), report("unknown", guessed = true)))
        assertEquals("5 received · 2 filtered · 1 merged", reportAccounting(5, rows))
        assertEquals("1 on map · 1 unpinned", ReportCounts(rows).breakdown)
        assertEquals("2 received · 2 filtered", reportAccounting(2, emptyList()))
    }

    @Test fun overlappingPinsCountMentionsOnceAndSeparateOnZoom() {
        val points = mapOf("a" to androidx.compose.ui.geometry.Offset.Zero,
            "b" to androidx.compose.ui.geometry.Offset(12f, 0f), "c" to androidx.compose.ui.geometry.Offset(40f, 0f))
        val ids = points.keys.toList()
        assertEquals(listOf(listOf("a", "b"), listOf("c")), reportStacks(ids, points, 1f, 1f))
        assertEquals(ids.map { listOf(it) }, reportStacks(ids, points, 2f, 1f))
        assertEquals("3 on map · 2 unpinned", reportBreakdown(5, 3))
        assertEquals("2 unpinned", reportBreakdown(2, 0))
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

    @Test fun overlapDoesNotGiveOtherReportsTheFirstArrow() {
        val east = ReportDirection.EAST
        val west = ReportDirection.WEST
        val unknown = ReportDirection.UNKNOWN
        assertEquals(east, ReportDirection.ofGroup(listOf(east, east)))
        assertEquals(unknown, ReportDirection.ofGroup(listOf(east, unknown)))
        assertEquals(unknown, ReportDirection.ofGroup(listOf(unknown, east)))
        assertEquals(ReportDirection.MIXED, ReportDirection.ofGroup(listOf(east, west)))
    }

    @Test fun sharedNumberNeverInheritsACategoryOrCourseFromTheSelectedRow() {
        val rows = reportRows(listOf(report("a", angle = 90.0),
            report("b", angle = 270.0, type = ThreatType.FPV), report("c", place = "Other")))
        val pair = groupRows(rows, listOf("a", "b"))
        for (order in listOf(pair, pair.reversed())) {
            val group = ReportStack(order)
            assertNull(group.commonType)
            assertEquals(ReportDirection.MIXED, group.direction)
            assertEquals("2", group.countLabel)
        }
        assertEquals(listOf("b"), groupRows(rows.drop(1), listOf("a", "b")).map { it.id })
        assertTrue(groupRows(rows.drop(2), listOf("a", "b")).isEmpty())
        assertEquals(rows, groupRows(rows, emptyList()))
    }

    @Test fun nearbyTouchAreasChooseOneVisibleNumberAtAnyScale() {
        val first = ReportStack(reportRows(listOf(report("a"))))
        val second = ReportStack(reportRows(listOf(report("b"))))
        val pos = androidx.compose.ui.geometry.Offset(30f, 20f)
        val pins = mapOf("a" to androidx.compose.ui.geometry.Offset.Zero, "b" to pos)
        val groups = listOf(first, second)
        fun tap(x: Float) = nearestReportStack(groups, pins, 2f, pos,
            androidx.compose.ui.geometry.Offset(x, 40f), 2f)
        assertSame(first, tap(53f))
        assertSame(second, tap(67f))
        assertNull(tap(200f))
    }

    @Test fun anAdvisoryIsNeverAPinAndMalformedKeysCannotShareASelection() {
        val data = RelayReport(null, listOf("NEPTUN"), Confidence.UNVERIFIED, false, now, false, advisory = true)
        val items = listOf("", "relay:", "notice").map { id ->
            Threat(id, now.minusSeconds(120), ThreatType.DRONE, listOf(ThreatPoint("Sample", 1.0, 2.0, null, false)),
                "", relay = data)
        }
        val row = neptunRows(items, now).single()
        assertFalse(row.canPin)
        assertTrue(row.details(now).contains("Updated 10:58:00"))
        assertTrue(row.caption(now).contains("2 min ago"))
        assertTrue(row.summary(now).contains("Direction unknown"))
        assertTrue(row.details(now).contains("Group size not specified."))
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
