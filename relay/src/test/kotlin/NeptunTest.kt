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
}
