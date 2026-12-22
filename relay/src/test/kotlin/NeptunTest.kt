package ua.olex.alerts.relay

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.sources.RelayTargets
import java.io.File
import java.time.Instant
import java.util.zip.GZIPInputStream

class NeptunTest {
    private val at = Instant.parse("2026-01-01T10:00:00Z")
    private fun row(id: String, fields: String) =
        """{"id":"$id","locality":"Example","lat":34.0,"lon":-121.0,"updatedAt":"$at","status":"active",$fields}"""
    private fun snapshot(vararg rows: String, stamp: Instant = at) = Neptun.snapshot(
        """{"serverTime":"$stamp","threats":[${rows.joinToString()}]}""", at)

    @Test fun providerAndIdentitiesSurviveIncludingAnUnclassifiedItem() {
        val a = row("one", """"type":"fpv","count":3,"heading":null""")
        val b = row("two", """"type":"future","heading":null""")
        val feed = RelayTargets.parse(snapshot(a, b, a).toString())
        assertTrue(feed.neptun)
        assertEquals(at, feed.generated)
        assertEquals(listOf(ThreatType.FPV, ThreatType.UNCLASSIFIED), feed.threats.map { it.type })
        assertEquals(3, feed.threats.first().relay?.count)
        assertNull(feed.threats.first().heading)
    }

    @Test fun nonLocationsHaveNoPointAndCannotTriggerNearbyPush() {
        val rows = listOf("areaOnly", "advisory", "destination").map {
            row(it, """"type":"uav","$it":true,"confidenceLevel":"high","heading":42""")
        }
        val feed = snapshot(*rows.toTypedArray())
        val parsed = RelayTargets.parse(feed.toString())
        assertEquals(3, parsed.threats.size)
        assertTrue(parsed.threats.all { it.points.single().lat == null && it.points.single().lon == null })
        assertEquals(listOf(null, null, 42.0), parsed.threats.map { it.heading })
        assertEquals(ua.olex.alerts.model.PointRole.TO, parsed.threats.last().points.single().role)
        assertTrue(feed.getAsJsonArray("targets").all { it.asJsonObject.get("confidence").asString == "LOW" })
        assertTrue(feed.getAsJsonArray("targets").all { it.asJsonObject.get("region").asBoolean })
        assertTrue(parsed.threats[1].relay!!.advisory)
    }

    @Test fun publishedDirectionsStayIndependentOfPointEligibilityAndGroupSize() {
        val rows = snapshot(
            row("north", """"type":"uav","destination":true,"presumptiveCourse":true,"heading":0,"confidenceLevel":"medium","count":4"""),
            row("west", """"type":"fpv","heading":270,"confidenceLevel":"high""""),
            row("invalid", """"type":"uav","heading":361,"confidenceLevel":"high""""),
            row("low", """"type":"uav","heading":87,"confidenceLevel":"low""""),
            row("mixed", """"type":"uav","areaOnly":true,"destination":true,"heading":41,"confidenceLevel":"high""""),
            row("notice", """"type":"uav","advisory":true,"destination":true,"heading":41,"confidenceLevel":"high""""),
            row("missing", """"type":"uav","heading":null,"confidenceLevel":"high""""),
        )
        val items = RelayTargets.parse(rows.toString()).threats
        assertEquals(listOf(0.0, 270.0, null, null, null, null, null), items.map { it.heading })
        assertEquals(4, items.first().relay?.count)
        assertNull(items.first().points.single().lat)
        assertNotNull(items[1].points.single().lat)
        val file = File.createTempFile("report-test", ".gz").apply { deleteOnExit(); delete() }
        ReplayRecord(file, at).recordPublic(at, rows.getAsJsonArray("targets"))
        val frame = GZIPInputStream(file.inputStream()).bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        val archived = frame.getAsJsonArray("frames")[0].asJsonArray[1].asJsonArray[0].asJsonArray
        assertTrue(archived[1].isJsonNull && archived[2].isJsonNull)
        assertEquals(0, archived[5].asInt)
        assertEquals("toward", archived[7].asString)
    }

    @Test fun expiredFailuresAndGenuineEmptyAreDistinct() {
        assertEquals(0, snapshot().getAsJsonArray("targets").size())
        assertEquals(0, snapshot(row("id", """"type":"kab"""").replace("active", "resolved")).getAsJsonArray("targets").size())
        assertTrue(runCatching { snapshot(stamp = at.minusSeconds(130)) }.isFailure)
        assertTrue(runCatching { Neptun.snapshot("{}", at) }.isFailure)
    }

    @Test fun archiveKeepsOldFramesAndDoesNotReplayACachedResponseTwice() {
        val file = File.createTempFile("neptun-test", ".gz").apply { deleteOnExit(); delete() }
        ReplayRecord(file, at).record(at.minusSeconds(90), emptyList())
        val targets = snapshot(row("id", """"type":"recon","areaOnly":true""")).getAsJsonArray("targets")
        ReplayRecord(file, at).recordPublic(at, targets)
        ReplayRecord(file, at).recordPublic(at.plusSeconds(5), targets)
        val data = GZIPInputStream(file.inputStream()).bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        assertEquals(2, data.get("version").asInt)
        assertEquals(2, data.getAsJsonArray("frames").size())
        val item = data.getAsJsonArray("frames")[1].asJsonArray[1].asJsonArray[0].asJsonArray
        assertEquals("NEPTUN", item[9].asString)
        assertTrue(item[1].isJsonNull && item[2].isJsonNull)
    }

    // The fused relay: NEPTUN tracks as reports for the tracker, beside the channels.
    private fun track(id: String, lat: Double, lon: Double, confirmed: Instant, extra: String = "") =
        """{"id":"$id","type":"uav","locality":"Example","lat":$lat,"lon":$lon,"updatedAt":"$confirmed","confirmedAt":"$confirmed",""" +
            """"status":"active","confidenceLevel":"high","count":3,"velocity":{"bearingDeg":90,"speedKmh":180}$extra}"""

    @Test fun readKeepsMeasuredMotionAndLeavesAreasWithoutPoints() {
        val body = """{"serverTime":"$at","threats":[${track("a", 49.0, 30.0, at.minusSeconds(60))},
            {"id":"b","type":"kab","region":"Sumy","lat":50.9,"lon":34.8,"areaOnly":true,"updatedAt":"$at","status":"active","heading":12},
            {"id":"c","type":"uav","lat":1,"lon":2,"updatedAt":"$at","status":"resolved"},
            {"id":"d","type":"uav","lat":49.5,"lon":31.0,"updatedAt":"$at","status":"active","velocity":null}]}"""
        val read = Neptun.read(body, at)
        assertEquals(setOf("neptun:a", "neptun:b", "neptun:d"), read.active)
        val a = read.tracks.single { it.key == "neptun:a" }
        assertEquals(90.0, a.heading!!, 0.0)
        assertEquals(180.0, a.speedKmh!!, 0.0)
        assertEquals(at.minusSeconds(60), a.at)
        assertEquals(3, a.count)
        assertNull(read.tracks.single { it.key == "neptun:d" }.speedKmh)
        val area = read.areas.single()
        assertTrue(area.get("region").asBoolean)
        assertNull(area.get("lat"))
        assertNull(area.get("heading"))
    }

    @Test fun aNeptunTrackStaysOneTargetAsItMovesAndEndsWhenNeptunDropsIt() {
        val tracker = ua.olex.alerts.sources.Tracker()
        val state = NeptunState()
        fun body(vararg rows: String, time: Instant) = """{"serverTime":"$time","threats":[${rows.joinToString()}]}"""
        state.apply(Neptun.read(body(track("a", 49.0, 30.0, at), time = at), at), tracker, at)
        // Five minutes later 40 km east: further than a channel's report would be joined, still NEPTUN's own track.
        val later = at.plusSeconds(300)
        state.apply(Neptun.read(body(track("a", 49.0, 30.55, later), time = later), later), tracker, later)
        val shown = tracker.snapshot(later.plusSeconds(60))
        assertEquals(1, shown.size)
        assertEquals(listOf("NEPTUN"), shown.single().sources)
        assertEquals(2, shown.single().trail.size)
        assertEquals(3, shown.single().count)
        // A minute after its last report it has flown on east at the measured speed.
        val est = requireNotNull(shown.single().estimate)
        assertTrue(est.second > 30.55)
        val feed = RelayTargets.parse(json(shown, 2, 2, later.plusSeconds(60), neptun = true))
        assertTrue(feed.neptun)
        assertTrue(feed.threats.single().relay!!.fused)
        assertNotNull(feed.threats.single().relay!!.estimate)
        // Gone from NEPTUN and nobody else reported it: gone from the map.
        val end = later.plusSeconds(10)
        state.apply(Neptun.read(body(time = end), end), tracker, end)
        assertEquals(0, tracker.snapshot(end).size)
    }

    @Test fun twoNeptunTracksSideBySideStayTwo() {
        val tracker = ua.olex.alerts.sources.Tracker()
        val state = NeptunState()
        val body = """{"serverTime":"$at","threats":[${track("a", 49.0, 30.0, at)},${track("b", 49.05, 30.05, at)}]}"""
        state.apply(Neptun.read(body, at), tracker, at)
        assertEquals(2, tracker.snapshot(at.plusSeconds(30)).size)
    }

    @Test fun theFusedFeedIsVersionThreeAndCreditsNeptunOnlyWithItsData() {
        val plain = JsonParser.parseString(json(emptyList(), 92, 90, at)).asJsonObject
        assertEquals(3, plain.get("version").asInt)
        assertNull(plain.get("provider"))
        val area = Neptun.read("""{"serverTime":"$at","threats":[{"id":"b","type":"kab","region":"Sumy","areaOnly":true,"updatedAt":"$at","status":"active"}]}""", at).areas
        val withArea = RelayTargets.parse(json(emptyList(), 92, 90, at, area, neptun = true))
        assertTrue(withArea.neptun)
        assertNull(withArea.threats.single().points.single().lat)
    }
}
